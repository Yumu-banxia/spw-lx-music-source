package com.lxs4spw.lx.source;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.JsonUtil;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Value;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 在 GraalJS 中运行 LX Music 自定义音源。
 *
 * <p>仅暴露 LX 文档声明的 {@code window.lx} 接口，不向脚本开放 Java 类、文件、进程或反射能力。
 * 宿主调用的 {@code musicUrl} 在独立工作线程执行；LX 风格的 {@code lx.request} 则同步完成，
 * 使脚本内常见的 Promise 链可在同一调用上下文中解析，避免 Java 与 JS 线程互等。</p>
 */
public final class LxSourceEngine implements AutoCloseable {
    private static final int QUALITY_TIMEOUT_SEC = 45;
    private static final int MAX_HTTP_BYTES = 16 * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final LxRuntimeProfile RUNTIME_PROFILE = LxRuntimeProfile.loadDefault();

    private final LxSourceScript script;
    private final Context context;
    private final AtomicInteger pending = new AtomicInteger();
    private final Map<Integer, CompletableFuture<Object>> responses = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "spw-lx-script");
        thread.setDaemon(true);
        return thread;
    });

    private volatile JsonObject sources = new JsonObject();
    private volatile boolean closed;
    private volatile boolean initializedAccepted;
    private volatile JsonObject updateAlert;

    public LxSourceEngine(LxSourceScript script) {
        this.script = script;
        this.context = Context.newBuilder("js")
                .allowHostAccess(HostAccess.EXPLICIT)
                .allowHostClassLookup(name -> false)
                .allowAllAccess(false)
                .option("engine.WarnInterpreterOnly", "false")
                .build();
        initialize();
    }

    private void initialize() {
        try {
            context.eval("js", Bootstrap.JS);
            Value bindings = context.getBindings("js");
            Value init = bindings.getMember("__lxInit");
            if (init == null || !init.canExecute()) throw new IllegalStateException("脚本引导层加载失败");
            JsonObject scriptInfo = new JsonObject();
            scriptInfo.addProperty("name", script.name());
            scriptInfo.addProperty("description", script.description());
            scriptInfo.addProperty("version", script.version());
            scriptInfo.addProperty("author", script.author());
            scriptInfo.addProperty("homepage", script.homepage());
            init.execute(this, scriptInfo.toString(), RUNTIME_PROFILE.json().toString());
            context.eval("js", script.script());
            Boolean ready = context.eval("js", "globalThis.__lxInitialized === true").asBoolean();
            if (!ready) throw new IllegalStateException("LX 音源未发送 inited 事件");
            Value requestHandler = bindings.getMember("__lxDispatchRequest");
            if (requestHandler == null || !requestHandler.canExecute()) {
                throw new IllegalStateException("LX 音源未注册 request 处理器");
            }
            initializedAccepted = true;
        } catch (Throwable t) {
            close();
            throw new IllegalStateException("初始化 LX 音源失败：" + message(t), t);
        }
    }
    /** 用于单元/离线验证：已声明的音源能力原始 JSON。 */
    public JsonObject declaredSources() {
        return sources.deepCopy();
    }

    /** 与第三方音源环境探针对齐的 13 项兼容检查。 */
    public JsonObject runtimeEnvironmentReport() {
        ensureOpen();
        try {
            Value result = context.eval("js", "JSON.stringify(globalThis.__lxRuntimeProbe())");
            if (result == null || !result.isString()) throw new IllegalStateException("运行环境探针没有返回 JSON");
            JsonObject report = JsonUtil.object(result.asString());
            JsonObject compatibility = new JsonObject();
            compatibility.addProperty("upstream", "lyswhut/lx-music-desktop");
            compatibility.addProperty("latestStable", RUNTIME_PROFILE.latestStable());
            compatibility.addProperty("previousStable", RUNTIME_PROFILE.previousStable());
            compatibility.addProperty("protocolVersion", RUNTIME_PROFILE.protocolVersion());
            compatibility.addProperty("checkedAt", RUNTIME_PROFILE.checkedAt());
            compatibility.addProperty("nextAuditDue", RUNTIME_PROFILE.nextAuditDue());
            compatibility.addProperty("auditDue", RUNTIME_PROFILE.auditDue());
            compatibility.addProperty("exactFeatures", RUNTIME_PROFILE.parityCount("exact"));
            compatibility.addProperty("normalizedFeatures", RUNTIME_PROFILE.parityCount("normalized"));
            compatibility.addProperty("differentFeatures", RUNTIME_PROFILE.parityCount("different"));
            compatibility.addProperty("unobservableFeatures", RUNTIME_PROFILE.parityCount("unobservable"));
            JsonArray unknown = new JsonArray();
            for (String field : RUNTIME_PROFILE.unsupportedFields()) unknown.add(field);
            compatibility.add("unsupportedFields", unknown);
            report.add("compatibility", compatibility);
            return report;
        } catch (Throwable t) {
            throw new IllegalStateException("运行环境探针失败：" + message(t), t);
        }
    }
    public static LxRuntimeProfile runtimeProfile() {
        return RUNTIME_PROFILE;
    }

    public String scriptName() {
        return script.name();
    }

    public JsonObject peekUpdateAlert() {
        return updateAlert == null ? null : updateAlert.deepCopy();
    }

    public void clearUpdateAlert() {
        updateAlert = null;
    }

    public boolean supportsPlatform(String platform) {
        return JsonUtil.obj(sources, platform) != null;
    }

    /** 返回脚本对指定平台声明的最高可用音质列表。 */
    public List<String> qualities(String platform) {
        JsonObject source = JsonUtil.obj(sources, platform);
        var array = JsonUtil.arr(source, "qualitys");
        if (array == null) return List.of();
        List<String> out = new ArrayList<>();
        for (var element : array) {
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                out.add(element.getAsString());
            }
        }
        return List.copyOf(out);
    }

    /**
     * 调用 LX 源 {@code musicUrl}。结果已经过协议校验：必须是 http(s) 直链，长度不超过 2048。
     */
    public boolean supportsAction(String platform, String action) {
        JsonObject source = JsonUtil.obj(sources, platform);
        if (source == null) return false;
        var actions = JsonUtil.arr(source, "actions");
        if (actions == null) return false;
        for (var element : actions) {
            if (element.isJsonPrimitive() && action.equals(element.getAsString())) return true;
        }
        return false;
    }

    public String requestAction(String platform, String action, String quality, JsonObject oldMusicInfo) {
        ensureOpen();
        if (!supportsPlatform(platform)) throw new IllegalArgumentException("LX 音源未声明支持平台：" + platform);
        if (!supportsAction(platform, action)) throw new IllegalStateException("LX 音源未声明动作：" + action);
        JsonObject request = new JsonObject();
        request.addProperty("source", platform);
        request.addProperty("action", action);
        JsonObject info = new JsonObject();
        info.addProperty("type", quality == null ? "128k" : quality);
        info.add("musicInfo", oldMusicInfo.deepCopy());
        request.add("info", info);
        int key = pending.incrementAndGet();
        CompletableFuture<Object> future = new CompletableFuture<>();
        responses.put(key, future);
        try {
            executor.submit(() -> callJsRequest(key, request.toString()));
            Object value = awaitFuture(future, QUALITY_TIMEOUT_SEC);
            return validateActionResult(action, value == null ? "" : String.valueOf(value));
        } finally {
            responses.remove(key);
        }
    }

    private static String validateActionResult(String action, String value) {
        JsonObject limits = JsonUtil.obj(RUNTIME_PROFILE.json(), "limits");
        if ("musicUrl".equals(action) || "pic".equals(action)) {
            String url = value == null ? "" : value.trim();
            long max = JsonUtil.num(limits, "musicUrlLength", 2048);
            if (!(url.startsWith("http://") || url.startsWith("https://")) || url.length() > max) {
                throw new IllegalStateException("音源返回地址不符合 " + action + " 协议限制");
            }
            return url;
        }
        if ("lyric".equals(action)) {
            JsonObject lyric;
            try {
                lyric = JsonUtil.object(value);
            } catch (Throwable t) {
                throw new IllegalStateException("音源歌词响应不是对象");
            }
            String main = JsonUtil.str(lyric, "lyric", "");
            long mainLimit = JsonUtil.num(limits, "lyricLength", 51200);
            if (main.isBlank() || main.length() > mainLimit) {
                throw new IllegalStateException("音源歌词正文为空或超过协议限制");
            }
            JsonObject clean = new JsonObject();
            clean.addProperty("lyric", main);
            clean.add("tlyric", optionalLyric(lyric, "tlyric", JsonUtil.num(limits, "translatedLyricLength", 5120)));
            clean.add("rlyric", optionalLyric(lyric, "rlyric", JsonUtil.num(limits, "romanLyricLength", 5120)));
            clean.add("lxlyric", optionalLyric(lyric, "lxlyric", JsonUtil.num(limits, "wordLyricLength", 8192)));
            return clean.toString();
        }
        return value;
    }

    private static JsonElement optionalLyric(JsonObject source, String key, long limit) {
        String text = JsonUtil.str(source, key, "");
        return !text.isBlank() && text.length() <= limit ? new com.google.gson.JsonPrimitive(text) : JsonNull.INSTANCE;
    }

    public String resolveMusicUrl(String platform, String requestedQuality, JsonObject oldMusicInfo) {
        String quality = chooseQuality(platform, requestedQuality);
        return normalizeResolvedUrl(requestAction(platform, "musicUrl", quality, oldMusicInfo));
    }
    private String chooseQuality(String platform, String requested) {
        List<String> available = qualities(platform);
        if (available.isEmpty()) throw new IllegalStateException("当前音源未声明任何音质：" + platform);
        if (requested != null && available.contains(requested)) return requested;
        for (String preferred : List.of("320k", "flac", "128k", "flac24bit")) {
            if (available.contains(preferred)) return preferred;
        }
        return available.get(0);
    }

    private static String normalizeResolvedUrl(Object raw) {
        if (raw == null) throw new IllegalStateException("音源返回空地址");
        String value = String.valueOf(raw).trim();
        // JS Promise 在返回给 Java 时已经自动展开；防御性处理异常包装。
        if (value.startsWith("{")) {
            JsonObject o = JsonUtil.object(value);
            value = JsonUtil.str(o, "url");
        }
        if (!(value.startsWith("http://") || value.startsWith("https://"))) {
            throw new IllegalStateException("音源返回了非 HTTP(S) 地址");
        }
        if (value.length() > 2048) throw new IllegalStateException("音源返回地址长度超过协议上限");
        return value;
    }

    private <T> T awaitFuture(CompletableFuture<T> future, int timeoutSec) {
        try {
            return future.get(timeoutSec, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException("LX 音源请求超时", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("LX 音源请求已被中断", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw new IllegalStateException("LX 音源请求失败：" + message(cause), cause);
        }
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("LX 音源已关闭");
    }

    // ---------------------------------------------------------------- 供 JS 调用的方法（必须 public）

    @HostAccess.Export
    public void __lxOnUpdateAlert(String alertJson) {
        try {
            JsonObject alert = JsonUtil.object(alertJson);
            updateAlert = alert.deepCopy();
        } catch (Throwable ignored) {
            updateAlert = null;
        }
    }

    @HostAccess.Export
    public void __lxOnInited(String infoJson) {
        try {
            JsonObject declared = JsonUtil.object(infoJson);
            this.sources = declared == null ? new JsonObject() : declared;
        } catch (Throwable ignored) {
            this.sources = new JsonObject();
        }
    }

    @HostAccess.Export
    public void __lxOnResponse(int key, boolean ok, String resultJson) {
        CompletableFuture<Object> future = responses.get(key);
        if (future == null) return;
        if (!ok) {
            future.completeExceptionally(new IllegalStateException(resultJson == null ? "LX 音源请求失败" : resultJson));
        } else {
            future.complete(resultJson == null ? "" : resultJson);
        }
    }

    @HostAccess.Export
    public String __lxDoRequest(String url, String method, String headersJson, String body, String formJson, int timeoutMs) {
        ensureOpen();
        try {
            return HttpBridge.request(url, method, headersJson, body, formJson, timeoutMs);
        } catch (Throwable t) {
            return JsonUtil.GSON.toJson(Map.of("error", message(t)));
        }
    }

    /** 在 script 工作线程上执行，允许脚本 Promise 回调运行。 */
    private void callJsRequest(int key, String requestJson) {
        try {
            Value fn = context.getBindings("js").getMember("__lxDispatchRequest");
            Object result = fn.execute(key, requestJson);
            // 通常由 $.then 自行回报；没有 Promise 的异常情况由 JS 层兜底。
        } catch (Throwable t) {
            __lxOnResponse(key, false, message(t));
        }
    }

    @HostAccess.Export
    public String __lxMd5Hex(String input) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("MD5").digest(String.valueOf(input).getBytes(StandardCharsets.UTF_8)));
        } catch (Throwable t) {
            throw new IllegalStateException(message(t));
        }
    }

    @HostAccess.Export
    public long __lxNanoTime() {
        return System.nanoTime();
    }
    @HostAccess.Export
    public String __lxRandomHex(int bytes) {
        byte[] out = new byte[Math.max(0, Math.min(256, bytes))];
        RANDOM.nextBytes(out);
        return java.util.HexFormat.of().formatHex(out);
    }

    @HostAccess.Export
    public String __lxAesEncryptBase64(String dataB64, String mode, String keyB64, String ivB64) {
        try {
            byte[] data = decodeB64(dataB64);
            byte[] key = decodeB64(keyB64);
            byte[] iv = decodeB64(ivB64);
            boolean ecb = iv.length == 0 || (mode != null && mode.toLowerCase(Locale.ROOT).contains("ecb"));
            Cipher cipher = Cipher.getInstance("AES/" + (ecb ? "ECB" : "CBC") + "/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), ecb ? null : new IvParameterSpec(iv));
            return Base64.getEncoder().encodeToString(cipher.doFinal(data));
        } catch (Throwable t) {
            throw new IllegalStateException(message(t));
        }
    }

    @HostAccess.Export
    public String __lxRsaEncryptBase64(String dataB64, String publicKey) {
        try {
            byte[] input = decodeB64(dataB64);
            if (input.length > 128) throw new IllegalArgumentException("RSA 明文超过 128 字节");
            byte[] padded = new byte[128];
            System.arraycopy(input, 0, padded, 128 - input.length, input.length);
            String pem = String.valueOf(publicKey).replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "").replaceAll("\\s+", "");
            var key = KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));
            Cipher cipher = Cipher.getInstance("RSA/ECB/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            return Base64.getEncoder().encodeToString(cipher.doFinal(padded));
        } catch (Throwable t) {
            throw new IllegalStateException(message(t));
        }
    }

    @HostAccess.Export
    public String __lxZlib(String operation, String dataB64) {
        try {
            byte[] input = decodeB64(dataB64);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            if ("deflate".equals(operation)) {
                Deflater deflater = new Deflater();
                deflater.setInput(input);
                deflater.finish();
                while (!deflater.finished()) {
                    int n = deflater.deflate(buffer);
                    if (n == 0) break;
                    out.write(buffer, 0, n);
                }
                deflater.end();
            } else {
                Inflater inflater = new Inflater();
                inflater.setInput(input);
                while (!inflater.finished()) {
                    int n = inflater.inflate(buffer);
                    if (n == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break;
                        continue;
                    }
                    out.write(buffer, 0, n);
                    if (out.size() > 16 * 1024 * 1024) throw new IllegalStateException("解压数据过大");
                }
                inflater.end();
            }
            return Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (Throwable t) {
            throw new IllegalStateException(message(t));
        }
    }

    @HostAccess.Export
    public void __lxLog(String level, String text) {
        String line = String.valueOf(text);
        if (line.length() > 1000) line = line.substring(0, 1000) + "…";
        System.out.println("[SPW LX JS/" + level + "] " + line);
    }
    @HostAccess.Export
    public String __lxScriptRaw() {
        return script.script();
    }
    @HostAccess.Export
    public String __lxScriptMd5Hex() {
        return __lxMd5Hex(script.script());
    }
    @HostAccess.Export
    public boolean __lxSourceInitAccepted() {
        return initializedAccepted && !closed;
    }

    private static byte[] decodeB64(String text) {
        if (text == null || text.isEmpty()) return new byte[0];
        return Base64.getDecoder().decode(text);
    }
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        executor.shutdownNow();
        for (CompletableFuture<Object> f : responses.values()) f.cancel(true);
        responses.clear();
        try {
            context.close(true);
        } catch (Throwable ignored) {
        }
    }

    public static String message(Throwable t) {
        if (t == null) return "未知错误";
        Throwable root = t;
        while ((root instanceof CompletionException || root instanceof ExecutionException) && root.getCause() != null) {
            root = root.getCause();
        }
        if (root instanceof PolyglotException pe) {
            String msg = pe.getMessage();
            return truncate(msg == null || msg.isBlank() ? "JavaScript 执行失败" : msg, 300);
        }
        String msg = root.getMessage();
        String head = root.getClass().getSimpleName() + (msg == null || msg.isBlank() ? "" : ": " + msg);
        return truncate(head, 300);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    /** LX 协议桥接前端。脚本自身仍按 LX 官方文档编写，无需修改。 */
    private static final class Bootstrap {
        static final String JS = load();

        private static String load() {
            try (InputStream in = Bootstrap.class.getResourceAsStream("/lx-bootstrap.js")) {
                if (in == null) throw new IllegalStateException("缺少 lx-bootstrap.js");
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (Throwable t) {
                throw new IllegalStateException("读取 JS 引导层失败", t);
            }
        }
    }
    private static final class HttpBridge {
        static String request(String url, String method, String headersJson, String body, String formJson, int timeoutMs) throws Exception {
            if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
                return JsonUtil.GSON.toJson(Map.of("error", "仅允许 http(s) URL"));
            }
            URI uri = URI.create(url);
            if (uri.getHost() == null) return JsonUtil.GSON.toJson(Map.of("error", "URL 无效"));
            HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(Math.min(Math.max(timeoutMs, 1000), 15_000));
            conn.setReadTimeout(Math.min(Math.max(timeoutMs, 1000), 60_000));
            conn.setRequestMethod(method == null || method.isBlank() ? "GET" : method.toUpperCase(Locale.ROOT));
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            if (headersJson != null && !headersJson.isBlank()) {
                JsonObject headers = JsonUtil.object(headersJson);
                for (String name : headers.keySet()) {
                    String value = JsonUtil.str(headers, name);
                    if (name.equalsIgnoreCase("host") || name.equalsIgnoreCase("content-length")) continue;
                    conn.setRequestProperty(name, value);
                }
            }
            byte[] payload = null;
            if (formJson != null && !formJson.isBlank()) {
                JsonObject form = JsonUtil.object(formJson);
                StringBuilder encoded = new StringBuilder();
                for (String name : form.keySet()) {
                    if (encoded.length() > 0) encoded.append('&');
                    encoded.append(URLEncoder.encode(name, StandardCharsets.UTF_8)).append('=')
                            .append(URLEncoder.encode(JsonUtil.str(form, name), StandardCharsets.UTF_8));
                }
                payload = encoded.toString().getBytes(StandardCharsets.UTF_8);
                if (conn.getRequestProperty("Content-Type") == null) {
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                }
            } else if (body != null && !body.isEmpty() && !body.equals("null")) {
                payload = body.getBytes(StandardCharsets.UTF_8);
                if (conn.getRequestProperty("Content-Type") == null) {
                    conn.setRequestProperty("Content-Type", body.trim().startsWith("{") || body.trim().startsWith("[")
                            ? "application/json" : "application/x-www-form-urlencoded");
                }
            }
            if (payload != null) {
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(payload);
                }
            }
            int status = conn.getResponseCode();
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.isBlank()) return JsonUtil.GSON.toJson(Map.of("error", "重定向缺少 Location"));
                String next = URI.create(url).resolve(location).toString();
                if (next.equals(url)) return JsonUtil.GSON.toJson(Map.of("error", "重定向循环"));
                return request(next, "GET", headersJson, null, null, timeoutMs);
            }
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (stream != null) {
                try (InputStream in = stream) {
                    byte[] buffer = new byte[16 * 1024];
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        bytes.write(buffer, 0, n);
                        if (bytes.size() > MAX_HTTP_BYTES) return JsonUtil.GSON.toJson(Map.of("error", "响应超过 16 MB 上限"));
                    }
                }
            }
            String text = bytes.toString(StandardCharsets.UTF_8);
            JsonObject result = new JsonObject();
            result.addProperty("statusCode", status);
            result.addProperty("statusMessage", conn.getResponseMessage() == null ? "" : conn.getResponseMessage());
            JsonObject responseHeaders = new JsonObject();
            conn.getHeaderFields().forEach((k, v) -> {
                if (k != null && v != null && !v.isEmpty()) responseHeaders.addProperty(k, String.join(", ", v));
            });
            result.add("headers", responseHeaders);
            result.addProperty("bytes", bytes.size());
            result.addProperty("body", text);
            conn.disconnect();
            return result.toString();
        }
    }
}
