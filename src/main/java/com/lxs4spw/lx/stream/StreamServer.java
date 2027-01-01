package com.lxs4spw.lx.stream;

import com.lxs4spw.lx.core.ConfigStore;
import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.host.CoverDiagnostics;
import com.lxs4spw.lx.host.HostCompatibility;
import com.lxs4spw.lx.library.CoverService;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.library.TrackStore;
import com.lxs4spw.lx.source.LxSourceEngine;
import com.lxs4spw.lx.source.SourceManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static com.lxs4spw.lx.host.CoverDiagnostics.Event.*;

/** 仅绑定 127.0.0.1 的音频 Range 桥，上游地址只保存在进程内。 */
public final class StreamServer {
    private static final String TAG = "stream";
    public static final int PREFERRED_PORT = 45331;
    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final int COPY_BUFFER = 32 * 1024;
    private static final long URL_TTL_MS = 4 * 60 * 1000L;

    private static volatile StreamServer instance;

    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final Map<String, CachedUrl> urlCache = new ConcurrentHashMap<>();
    private final AtomicLong served = new AtomicLong();
    private final CoverDiagnostics diagnostics = HostCompatibility.covers();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private volatile ServerSocket server;
    private volatile ExecutorService pool;
    private volatile int port = -1;

    private StreamServer() {}

    public static synchronized int start() {
        StreamServer current = instance;
        if (current != null && current.server != null) return current.port;
        StreamServer created = new StreamServer();
        for (int candidate : new int[] {PREFERRED_PORT, 0}) {
            ServerSocket socket = null;
            try {
                socket = new ServerSocket();
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), candidate), 48);
                ExecutorService executor = Executors.newFixedThreadPool(8, runnable -> {
                    Thread t = new Thread(runnable, "spw-lx-stream");
                    t.setDaemon(true);
                    return t;
                });
                created.server = socket;
                created.pool = executor;
                created.port = socket.getLocalPort();
                instance = created;
                ServerSocket bound = socket;
                Thread acceptor = new Thread(() -> created.acceptLoop(bound), "spw-lx-stream-accept");
                acceptor.setDaemon(true);
                acceptor.start();
                Log.i(TAG, "回环流服务已启动：" + created.baseUrl());
                return created.port;
            } catch (Throwable t) {
                closeQuietly(socket);
                Log.w(TAG, "监听端口 " + candidate + " 失败：" + t);
            }
        }
        Log.w(TAG, "回环流服务启动失败");
        return -1;
    }

    public static synchronized void stop() {
        StreamServer current = instance;
        instance = null;
        if (current == null) return;
        current.stopped.set(true);
        closeQuietly(current.server);
        for (Socket socket : current.clients) closeQuietly(socket);
        current.clients.clear();
        ExecutorService executor = current.pool;
        if (executor != null) executor.shutdownNow();
        current.urlCache.clear();
        Log.i(TAG, "回环流服务已停止，累计响应 " + current.served.get() + " 次");
    }

    public static StreamServer get() {
        return instance;
    }

    public int port() {
        return port;
    }

    public String baseUrl() {
        int p = port;
        return p <= 0 ? null : "http://127.0.0.1:" + p;
    }

    public String url(String trackId, String quality) {
        String base = baseUrl();
        if (base == null) return null;
        String q = quality == null || quality.isBlank() ? "auto" : quality;
        return base + "/lx/" + trackId + "?q=" + q;
    }

    public String coverUrl(String trackId) {
        String base = baseUrl();
        return base == null || trackId == null || trackId.isBlank() ? null : base + "/cover/" + trackId;
    }

    public void clearResolvedCache() {
        urlCache.clear();
    }

    public boolean owns(String url) {
        String base = baseUrl();
        return base != null && url != null && (url.startsWith(base + "/lx/") || url.startsWith(base + "/cover/"));
    }

    private void acceptLoop(ServerSocket bound) {
        while (!stopped.get() && bound != null && !bound.isClosed()) {
            try {
                Socket socket = bound.accept();
                clients.add(socket);
                ExecutorService executor = pool;
                if (executor == null) {
                    closeQuietly(socket);
                    clients.remove(socket);
                    continue;
                }
                executor.submit(() -> {
                    try {
                        handle(socket);
                    } catch (Throwable t) {
                        Log.d(TAG, "连接处理异常：" + t);
                    } finally {
                        clients.remove(socket);
                        closeQuietly(socket);
                    }
                });
            } catch (Throwable t) {
                if (!stopped.get()) Log.d(TAG, "accept 失败：" + t);
            }
        }
    }

    private void handle(Socket socket) throws IOException {
        socket.setSoTimeout(READ_TIMEOUT_MS);
        InputStream in = socket.getInputStream();
        String requestLine = readLine(in);
        if (requestLine == null || requestLine.isBlank()) return;
        String[] parts = requestLine.split(" ");
        String method = parts[0].toUpperCase(Locale.ROOT);
        String target = parts.length > 1 ? parts[1] : "/";
        String range = null;
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            if (line.substring(0, colon).trim().equalsIgnoreCase("Range")) {
                range = line.substring(colon + 1).trim();
            }
        }
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            respondText(socket, 405, "method not allowed");
            return;
        }
        URI requestUri;
        try {
            requestUri = URI.create("http://127.0.0.1" + target);
        } catch (Throwable t) {
            respondText(socket, 400, "bad request");
            return;
        }
        String path = requestUri.getPath();
        String prefix = path == null ? "" : path.startsWith("/lx/") ? "/lx/" : path.startsWith("/cover/") ? "/cover/" : "";
        if (prefix.isEmpty()) {
            Log.w(TAG, "未识别回环请求：" + target);
            respondText(socket, 404, "not found");
            return;
        }
        String id = path.substring(prefix.length());
        if ("/cover/".equals(prefix)) {
            diagnostics.count("HEAD".equals(method) ? HEAD : GET);
            try {
                serveCover(socket, method, id);
            } catch (IOException | RuntimeException error) {
                diagnostics.failure(HTTP_ERROR, error);
                throw error;
            }
            return;
        }
        if (id.isEmpty() || id.contains("/")) {
            respondText(socket, 404, "not found");
            return;
        }
        TrackRecord track = TrackStore.get(id);
        if (track == null) {
            Log.w(TAG, "曲目映射不存在：" + id + "，请求 " + path);
            respondText(socket, 404, "unknown track");
            return;
        }
        String quality = queryParam(requestUri.getRawQuery(), "q");
        serveTrack(socket, method, range, track, quality);
    }

    private void serveTrack(Socket socket, String method, String rangeHeader, TrackRecord track, String requestedQuality) throws IOException {
        served.incrementAndGet();
        try {
            Upstream upstream = openUpstream(track, requestedQuality, rangeHeader);
            if (upstream == null) {
                respondText(socket, 502, "source resolve failed");
                return;
            }
            try {
                forward(socket, method, upstream, rangeHeader);
            } finally {
                upstream.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, "音频代理失败（" + track.platform() + " " + track.id() + "）：" + brief(t));
            try { respondText(socket, 502, "upstream error"); } catch (Throwable ignored) { }
        }
    }

    private void serveCover(Socket socket, String method, String id) throws IOException {
        if (id.isEmpty() || id.contains("/") || TrackStore.get(id) == null) {
            respondText(socket, 404, "unknown track");
            diagnostics.count(NOT_FOUND);
            return;
        }
        served.incrementAndGet();
        byte[] bytes = CoverService.coverForTrack(id);
        if (bytes == null || bytes.length == 0) {
            respondText(socket, 404, "cover not found");
            diagnostics.count(NOT_FOUND);
            return;
        }
        String type = imageType(bytes);
        String head = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Cache-Control: public, max-age=86400\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        if (!"HEAD".equals(method)) out.write(bytes);
        out.flush();
        diagnostics.count(OK);
    }

    private static String imageType(byte[] bytes) {
        if (bytes.length >= 8 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') return "image/png";
        if (bytes.length >= 3 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') return "image/gif";
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F') return "image/webp";
        return "image/jpeg";
    }
    private Upstream openUpstream(TrackRecord track, String requestedQuality, String rangeHeader) throws Exception {
        String key = track.id() + "|" + (requestedQuality == null ? "auto" : requestedQuality);
        CachedUrl cached = urlCache.get(key);
        String resolved = null;
        if (cached != null && cached.expiresAt() > System.currentTimeMillis()) resolved = cached.url();
        if (resolved == null) {
            LxSourceEngine engine = SourceManager.ensureLoaded();
            String quality = SourceManager.pickQuality(engine, track.oldMusicInfo(), requestedQuality);
            if (quality == null) throw new IllegalStateException("LX 音源与曲目没有共同支持的音质");
            resolved = engine.resolveMusicUrl(track.platform(), quality, track.oldMusicInfo());
            urlCache.put(key, new CachedUrl(resolved, System.currentTimeMillis() + URL_TTL_MS));
        }
        Upstream first = connect(resolved, rangeHeader, false);
        if (first.responseCode == 401 || first.responseCode == 403 || first.responseCode == 404 || first.responseCode == 410) {
            first.close();
            urlCache.remove(key);
            LxSourceEngine engine = SourceManager.ensureLoaded();
            String quality = SourceManager.pickQuality(engine, track.oldMusicInfo(), requestedQuality);
            if (quality == null) throw new IllegalStateException("LX 音源与曲目没有共同支持的音质");
            String refreshed = engine.resolveMusicUrl(track.platform(), quality, track.oldMusicInfo());
            urlCache.put(key, new CachedUrl(refreshed, System.currentTimeMillis() + URL_TTL_MS));
            return connect(refreshed, rangeHeader, true);
        }
        return first;
    }

    private Upstream connect(String url, String rangeHeader, boolean refreshed) throws IOException {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (Throwable t) {
            throw new IOException("音源返回 URL 格式无效");
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null) {
            throw new IOException("上游 URL 不受支持");
        }
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        connection.setRequestProperty("Accept", "*/*");
        if (rangeHeader != null && !rangeHeader.isBlank()) connection.setRequestProperty("Range", rangeHeader);
        connection.connect();
        int code = connection.getResponseCode();
        if (refreshed) Log.d(TAG, "刷新音频地址并重试：" + code);
        return new Upstream(connection, code);
    }

    private static void forward(Socket socket, String method, Upstream upstream, String rangeHeader) throws IOException {
        HttpURLConnection connection = upstream.connection;
        int code = upstream.responseCode;
        if (!(code == 200 || code == 206 || code == 416)) {
            respondText(socket, code == 416 ? 416 : 502, "upstream " + code);
            return;
        }
        String contentType = connection.getContentType();
        if (contentType == null || contentType.isBlank()) contentType = "audio/mpeg";
        String upstreamRange = connection.getHeaderField("Content-Range");
        long upstreamLength = parseLong(connection.getHeaderField("Content-Length"), -1L);
        InputStream source = code == 416 ? connection.getErrorStream() : connection.getInputStream();

        Range requested = Range.parse(rangeHeader);
        if (code == 200 && requested != null && method.equals("GET")) {
            long total = upstreamLength;
            long start = requested.start();
            if (requested.suffix() > 0 && total >= 0) start = Math.max(0L, total - requested.suffix());
            if (total >= 0 && start >= total) {
                respondText(socket, 416, "range not satisfiable");
                return;
            }
            if (source != null) skipFully(source, start);
            long end = requested.end();
            if (end < 0) end = total >= 0 ? total - 1 : -1;
            if (end >= 0 && end < start) {
                respondText(socket, 416, "range not satisfiable");
                return;
            }
            long length = end >= 0 ? end - start + 1 : -1;
            StringBuilder head = new StringBuilder();
            head.append("HTTP/1.1 206 Partial Content\r\n");
            head.append("Content-Type: ").append(contentType).append("\r\n");
            head.append("Accept-Ranges: bytes\r\n");
            if (total >= 0) {
                head.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(total).append("\r\n");
            }
            if (length >= 0) head.append("Content-Length: ").append(length).append("\r\n");
            head.append("Connection: close\r\n\r\n");
            OutputStream out = socket.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
            copyLimited(source, out, length);
            out.flush();
            return;
        }

        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
        head.append("Content-Type: ").append(contentType).append("\r\n");
        head.append("Accept-Ranges: bytes\r\n");
        if (upstreamRange != null) head.append("Content-Range: ").append(upstreamRange).append("\r\n");
        if (upstreamLength >= 0) head.append("Content-Length: ").append(upstreamLength).append("\r\n");
        head.append("Connection: close\r\n\r\n");
        OutputStream out = socket.getOutputStream();
        out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (!"HEAD".equals(method) && source != null) {
            copyLimited(source, out, upstreamLength);
        }
        out.flush();
    }

    private record Upstream(HttpURLConnection connection, int responseCode) {
        void close() {
            try {
                if (responseCode >= 400 && connection.getErrorStream() != null) {
                    try (InputStream ignored = connection.getErrorStream()) { }
                }
            } catch (Throwable ignored) { }
            try { connection.disconnect(); } catch (Throwable ignored) { }
        }
    }

    private record CachedUrl(String url, long expiresAt) {}

    private record Range(long start, long end, long suffix) {
        static Range parse(String text) {
            if (text == null) return null;
            String value = text.trim().toLowerCase(Locale.ROOT);
            if (!value.startsWith("bytes=") || value.indexOf(',') >= 0) return null;
            String spec = value.substring(6).trim();
            int dash = spec.indexOf('-');
            if (dash < 0) return null;
            try {
                String left = spec.substring(0, dash).trim();
                String right = spec.substring(dash + 1).trim();
                if (left.isEmpty()) {
                    long suffix = Long.parseLong(right);
                    return suffix <= 0 ? null : new Range(0, -1, suffix);
                }
                long start = Long.parseLong(left);
                long end = right.isEmpty() ? -1 : Long.parseLong(right);
                if (start < 0 || (end >= 0 && end < start)) return null;
                return new Range(start, end, 0);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    private static void skipFully(InputStream in, long count) throws IOException {
        long remaining = count;
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped <= 0) {
                if (in.read() < 0) throw new IOException("上游音频短于请求偏移");
                skipped = 1;
            }
            remaining -= skipped;
        }
    }

    private static void copyLimited(InputStream in, OutputStream out, long limit) throws IOException {
        if (in == null) return;
        byte[] buffer = new byte[COPY_BUFFER];
        long remaining = limit;
        while (remaining != 0) {
            int want = remaining < 0 ? buffer.length : (int) Math.min(buffer.length, remaining);
            int n = in.read(buffer, 0, want);
            if (n < 0) break;
            out.write(buffer, 0, n);
            if (remaining > 0) remaining -= n;
        }
    }

    private static void respondText(Socket socket, int status, String message) throws IOException {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + " " + reason(status) + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static String reason(int status) {
        return switch (status) {
            case 200 -> "OK";
            case 206 -> "Partial Content";
            case 400 -> "Bad Request";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 416 -> "Range Not Satisfiable";
            case 502 -> "Bad Gateway";
            default -> "Error";
        };
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') {
                byte[] b = out.toByteArray();
                int len = b.length;
                if (len > 0 && b[len - 1] == '\r') len--;
                return new String(b, 0, len, StandardCharsets.ISO_8859_1);
            }
            out.write(c);
            if (out.size() > 16 * 1024) throw new IOException("header too large");
        }
        return out.size() == 0 ? null : out.toString(StandardCharsets.ISO_8859_1);
    }

    private static String queryParam(String query, String wanted) {
        if (query == null || query.isBlank()) return null;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            if (!wanted.equals(key)) continue;
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            try { return URLDecoder.decode(value, StandardCharsets.UTF_8); } catch (Throwable ignored) { return value; }
        }
        return null;
    }

    private static long parseLong(String text, long fallback) {
        try { return text == null ? fallback : Long.parseLong(text.trim()); }
        catch (Throwable ignored) { return fallback; }
    }

    private static String brief(Throwable t) {
        if (t == null) return "null";
        String msg = t.getMessage();
        String out = t.getClass().getSimpleName() + (msg == null ? "" : ": " + msg);
        return out.length() <= 240 ? out : out.substring(0, 240) + "…";
    }

    private static void closeQuietly(ServerSocket socket) {
        try { if (socket != null) socket.close(); } catch (Throwable ignored) { }
    }

    private static void closeQuietly(Socket socket) {
        try { if (socket != null) socket.close(); } catch (Throwable ignored) { }
    }
}
