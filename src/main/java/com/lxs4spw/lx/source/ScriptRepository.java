package com.lxs4spw.lx.source;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.ConfigStore;
import com.lxs4spw.lx.core.DataPaths;
import com.lxs4spw.lx.core.JsonUtil;
import com.lxs4spw.lx.core.Log;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;

/** 从网络地址、LX 用户源索引或独立 JS 文件读取音源，并解压 LX 的 {@code gz_} 存储格式。 */
public final class ScriptRepository {
    private static final String TAG = "script-repo";
    private static final int MAX_DOWNLOAD_BYTES = 16 * 1024 * 1024;
    private static final int MAX_SCRIPT_BYTES = 32 * 1024 * 1024;
    private static final Pattern META = Pattern.compile("(?m)^\\s*\\*?\\s*@(name|description|version|author|homepage)\\s+(.+?)\\s*$");

    private ScriptRepository() {}

    public static LxSourceScript loadConfigured() throws Exception {
        String remoteUrl = ConfigStore.getString("source.json", "script.url", "").trim();
        String prefer = ConfigStore.getString("source.json", "script.preferName", "").trim();
        int index = Math.max(0, ConfigStore.getInt("source.json", "script.index", 0));
        if (!remoteUrl.isEmpty()) {
            return loadFromUrl(remoteUrl, prefer, index);
        }
        String configured = ConfigStore.getString("source.json", "script.path", "").trim();
        Path path = configured.isEmpty() ? DataPaths.defaultSourceIndex() : Path.of(configured);
        if (!Files.isRegularFile(path)) {
            throw new IllegalStateException("找不到 LX 音源文件：" + path);
        }
        String raw = Files.readString(path, StandardCharsets.UTF_8);
        try {
            return selectFromDocument(raw, path, prefer, index, path.getFileName().toString());
        } catch (IllegalArgumentException jsonFailed) {
            String script = decodeStoredScript(raw).trim();
            return describe(script, path, 0);
        }
    }

    /** 下载并识别网络音源。仅允许 HTTP/HTTPS，错误信息会移除查询参数。 */
    public static LxSourceScript loadFromUrl(String urlText, String prefer, int index) throws Exception {
        URI uri = parseHttpUri(urlText);
        String safe = redact(uri);
        Log.i(TAG, "正在下载网络音源：" + safe);
        byte[] body = download(uri, safe);
        String text = new String(body, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String filename = pathFilename(uri);
        LxSourceScript script;
        try {
            script = selectFromDocument(text, Path.of(uri.getHost() == null ? "remote" : uri.getHost()), prefer, index, filename);
        } catch (IllegalArgumentException notIndex) {
            String decoded = decodeStoredScript(text.trim());
            if (decoded.trim().isEmpty()) throw new IllegalStateException("网络音源返回空内容");
            script = describe(decoded, Path.of(uri.getHost() == null ? "remote" : uri.getHost()), 0);
        }
        Log.i(TAG, "网络音源下载完成：" + script.label() + "，共 " + body.length + " 字节");
        return script;
    }

    public static List<LxSourceScript> listIndex(Path path) throws Exception {
        String text = Files.readString(path, StandardCharsets.UTF_8);
        return parseIndex(text, path);
    }

    private static LxSourceScript selectFromDocument(
            String raw, Path origin, String prefer, int requestedIndex, String filename) throws Exception {
        String text = raw == null ? "" : raw;
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String trimmed = text.trim();
        if (trimmed.isEmpty()) throw new IllegalArgumentException("音源内容为空");
        if (trimmed.startsWith("{")) {
            List<LxSourceScript> all = parseIndexOrSingle(trimmed, origin);
            return choose(all, prefer, requestedIndex);
        }
        String decoded = decodeStoredScript(trimmed);
        return describe(decoded, origin, 0);
    }

    private static List<LxSourceScript> parseIndexOrSingle(String text, Path origin) throws Exception {
        JsonObject root = JsonUtil.object(text);
        if (JsonUtil.arr(root, "userApis") != null) return parseIndexObject(root, origin);
        String stored = JsonUtil.str(root, "script");
        if (!stored.isBlank()) {
            String script = decodeStoredScript(stored);
            LxSourceScript meta = describe(script, origin, 0);
            String name = JsonUtil.str(root, "name");
            if (!name.isBlank()) {
                meta = new LxSourceScript(name, first(JsonUtil.str(root, "description"), meta.description()),
                        first(JsonUtil.str(root, "version"), meta.version()),
                        first(JsonUtil.str(root, "author"), meta.author()),
                        first(JsonUtil.str(root, "homepage"), meta.homepage()), script, origin, 0);
            }
            return List.of(meta);
        }
        throw new IllegalArgumentException("JSON 中缺少 userApis 或 script");
    }

    private static List<LxSourceScript> parseIndex(String text, Path origin) throws Exception {
        return parseIndexObject(JsonUtil.object(text), origin);
    }

    private static List<LxSourceScript> parseIndexObject(JsonObject root, Path origin) throws Exception {
        JsonArray apis = JsonUtil.arr(root, "userApis");
        if (apis == null) throw new IllegalArgumentException("音源索引缺少 userApis 数组");
        List<LxSourceScript> result = new ArrayList<>();
        for (int i = 0; i < apis.size(); i++) {
            JsonElement item = apis.get(i);
            if (!item.isJsonObject()) continue;
            JsonObject object = item.getAsJsonObject();
            String stored = JsonUtil.str(object, "script");
            if (stored.isBlank()) continue;
            String script;
            try {
                script = decodeStoredScript(stored);
            } catch (Throwable t) {
                Log.w(TAG, "解压第 " + i + " 个 LX 音源失败：" + t);
                continue;
            }
            LxSourceScript meta = describe(script, origin, i);
            String name = JsonUtil.str(object, "name");
            if (!name.isBlank()) {
                meta = new LxSourceScript(name, first(JsonUtil.str(object, "description"), meta.description()),
                        first(JsonUtil.str(object, "version"), meta.version()),
                        first(JsonUtil.str(object, "author"), meta.author()),
                        first(JsonUtil.str(object, "homepage"), meta.homepage()), script, origin, i);
            }
            result.add(meta);
        }
        return List.copyOf(result);
    }

    private static LxSourceScript choose(List<LxSourceScript> all, String prefer, int requestedIndex) {
        if (all.isEmpty()) throw new IllegalStateException("音源索引中没有可用条目");
        if (prefer != null && !prefer.isBlank()) {
            String needle = prefer.toLowerCase(Locale.ROOT);
            for (LxSourceScript candidate : all) {
                if (candidate.name().toLowerCase(Locale.ROOT).contains(needle)) return candidate;
            }
            Log.w(TAG, "未找到名称包含「" + prefer + "」的音源，改用索引选择");
        }
        return all.get(Math.floorMod(requestedIndex, all.size()));
    }

    public static String decodeStoredScript(String stored) throws Exception {
        String text = stored == null ? "" : stored;
        if (!text.startsWith("gz_")) return text;
        byte[] compressed;
        try {
            compressed = Base64.getDecoder().decode(text.substring(3).trim());
        } catch (IllegalArgumentException e) {
            compressed = Base64.getMimeDecoder().decode(text.substring(3));
        }
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, compressed.length * 4));
            byte[] buffer = new byte[16 * 1024];
            while (!inflater.finished()) {
                int n = inflater.inflate(buffer);
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break;
                    continue;
                }
                out.write(buffer, 0, n);
                if (out.size() > MAX_SCRIPT_BYTES) throw new IllegalStateException("脚本解压后超过 32 MB");
            }
            return out.toString(StandardCharsets.UTF_8);
        } finally {
            inflater.end();
        }
    }

    private static URI parseHttpUri(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("网络音源地址为空");
        URI uri;
        try {
            uri = URI.create(text.trim());
        } catch (Throwable t) {
            throw new IllegalArgumentException("网络音源地址格式无效");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) {
            throw new IllegalArgumentException("网络音源仅支持 HTTP 或 HTTPS 地址");
        }
        if (uri.getUserInfo() != null) throw new IllegalArgumentException("网络音源地址不能包含用户信息");
        return uri;
    }

    private static byte[] download(URI uri, String safeLabel) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(30_000);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/javascript,text/javascript,application/json,text/plain,*/*");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("User-Agent", "SPW-LX-Source/0.1.0");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("网络音源返回 HTTP " + status + "：" + safeLabel);
            }
            URI finalUri = connection.getURL().toURI();
            parseHttpUri(finalUri.toString());
            int declared = connection.getContentLength();
            if (declared > MAX_DOWNLOAD_BYTES) {
                throw new IllegalStateException("网络音源超过 16 MB 下载上限");
            }
            String encoding = connection.getContentEncoding();
            InputStream stream = connection.getInputStream();
            if (encoding != null && encoding.toLowerCase(Locale.ROOT).contains("gzip")) {
                stream = new GZIPInputStream(stream);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(8192, declared > 0 ? declared : 8192));
            try (InputStream in = stream) {
                byte[] buffer = new byte[16 * 1024];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                    if (out.size() > MAX_DOWNLOAD_BYTES) throw new IllegalStateException("网络音源超过 16 MB 下载上限");
                }
            }
            return out.toByteArray();
        } catch (IllegalStateException safe) {
            throw safe;
        } catch (Throwable ignored) {
            // 底层网络异常可能带有完整 URL 查询参数，不保留异常链。
            throw new IllegalStateException("网络音源下载失败：" + safeLabel);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
    private static String pathFilename(URI uri) {
        String path = uri.getPath();
        if (path == null) return "";
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private static String redact(URI uri) {
        String scheme = uri.getScheme() == null ? "http" : uri.getScheme();
        String host = uri.getHost() == null ? "unknown" : uri.getHost();
        String path = uri.getPath() == null ? "" : uri.getPath();
        return scheme + "://" + host + path;
    }

    private static LxSourceScript describe(String script, Path origin, int index) {
        String head = script.length() > 8192 ? script.substring(0, 8192) : script;
        Matcher m = META.matcher(head);
        String name = "", description = "", version = "", author = "", homepage = "";
        while (m.find()) {
            switch (m.group(1)) {
                case "name" -> name = m.group(2).trim();
                case "description" -> description = m.group(2).trim();
                case "version" -> version = m.group(2).trim();
                case "author" -> author = m.group(2).trim();
                case "homepage" -> homepage = m.group(2).trim();
                default -> { }
            }
        }
        return new LxSourceScript(name, description, version, author, homepage, script, origin, index);
    }

    private static String first(String a, String b) {
        return a == null || a.isBlank() ? (b == null ? "" : b) : a;
    }
}
