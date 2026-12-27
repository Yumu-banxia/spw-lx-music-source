package com.lxs4spw.lx.lyrics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.JsonUtil;
import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.core.PluginPaths;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.source.LxSourceEngine;
import com.lxs4spw.lx.source.SourceManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

/** 歌词读取、平台回退、双语合并和缓存。 */
public final class LyricService {
    private static final String TAG = "lyrics";
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Pattern TIME_TAG = Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern LTE_TAG = Pattern.compile("\\[(\\d{1,2}:\\d{2}(?:[.:]\\d{1,3})?)]");

    private LyricService() {}

    /** 查询歌词。返回 LRC 文本，找不到时返回空字符串。 */
    public static String lyricsFor(TrackRecord track) {
        if (track == null) return "";
        Path sidecar = sidecarLyrics(track);
        if (sidecar != null) {
            try {
                String text = Files.readString(sidecar, StandardCharsets.UTF_8);
                if (!text.isBlank()) return text;
            } catch (Throwable ignored) { }
        }
        Path cache = cacheFile(track.id());
        if (Files.isRegularFile(cache)) {
            try {
                String text = Files.readString(cache, StandardCharsets.UTF_8);
                if (!text.isBlank()) return text;
            } catch (Throwable ignored) { }
        }
        String lyric = fetch(track);
        if (lyric != null && !lyric.isBlank()) {
            writeCache(cache, lyric);
            return lyric;
        }
        return "";
    }

    public static String fetchAndWriteSidecar(TrackRecord track, Path audioFile) {
        String lyric = lyricsFor(track);
        if (lyric == null || lyric.isBlank() || audioFile == null) return lyric == null ? "" : lyric;
        Path sidecar = sibling(audioFile, ".lrc");
        try { Files.writeString(sidecar, lyric, StandardCharsets.UTF_8); }
        catch (Throwable t) { Log.d(TAG, "写入歌词文件失败：" + t); }
        return lyric;
    }

    public static Path sidecarLyrics(TrackRecord track) {
        if (track == null || track.localPath().isBlank()) return null;
        try { return sibling(Path.of(track.localPath()), ".lrc"); }
        catch (Throwable ignored) { return null; }
    }

    private static String fetch(TrackRecord track) {
        LxSourceEngine engine;
        if (SourceManager.isLoaded()) {
            try {
                engine = SourceManager.ensureLoaded();
                if (engine.supportsAction(track.platform(), "lyric")) {
                    String raw = engine.requestAction(track.platform(), "lyric", "128k", track.oldMusicInfo());
                    String parsed = parseLyricPayload(raw);
                    if (!parsed.isBlank()) return parsed;
                }
            } catch (Throwable t) {
                Log.d(TAG, "音源歌词动作失败：" + t);
            }
        }
        String lyric = switch (track.platform()) {
            case "wy" -> wy(track);
            case "tx" -> tx(track);
            case "kw" -> kw(track);
            case "kg" -> kg(track);
            case "mg" -> mg(track);
            default -> "";
        };
        if (lyric != null && lyric.length() > 20 * 1024) lyric = lyric.substring(0, 20 * 1024);
        return lyric == null ? "" : lyric.trim();
    }

    private static String parseLyricPayload(String raw) {
        if (raw == null) return "";
        String text = raw.trim();
        if (text.isEmpty()) return "";
        if ((text.startsWith("http://") || text.startsWith("https://")) && text.length() <= 2048) {
            try { text = httpGet(text, null); } catch (Throwable ignored) { return ""; }
        }
        if (text.startsWith("{")) {
            try {
                JsonObject root = JsonUtil.object(text);
                String lyric = firstLyricField(root);
                String trans = JsonUtil.str(root, "tlyric");
                if (lyric.isBlank()) lyric = JsonUtil.str(JsonUtil.obj(root, "lrc"), "lyric");
                if (trans.isBlank()) trans = JsonUtil.str(JsonUtil.obj(root, "tlyric"), "lyric");
                if (!lyric.isBlank()) return merge(lyric, trans);
            } catch (Throwable ignored) { }
        }
        return normalize(text);
    }

    private static String firstLyricField(JsonObject root) {
        String direct = JsonUtil.str(root, "lyric");
        if (!direct.isBlank()) return direct;
        direct = JsonUtil.str(root, "lrc");
        if (!direct.isBlank()) return direct;
        JsonObject data = JsonUtil.obj(root, "data");
        if (data != null) {
            String value = JsonUtil.str(data, "lyric");
            if (!value.isBlank()) return value;
        }
        return "";
    }

    private static String wy(TrackRecord track) {
        try {
            String id = JsonUtil.str(track.oldMusicInfo(), "songmid");
            String body = httpGet("https://music.163.com/api/song/lyric?id=" + enc(id) + "&lv=-1&kv=-1&tv=-1",
                    Map.of("Referer", "https://music.163.com/", "User-Agent", "Mozilla/5.0"));
            JsonObject root = JsonUtil.object(body);
            String lyric = JsonUtil.str(JsonUtil.obj(root, "lrc"), "lyric");
            String trans = JsonUtil.str(JsonUtil.obj(root, "tlyric"), "lyric");
            return merge(lyric, trans);
        } catch (Throwable t) { return ""; }
    }

    private static String tx(TrackRecord track) {
        try {
            String mid = firstNonBlank(JsonUtil.str(track.oldMusicInfo(), "songmid"), JsonUtil.str(track.oldMusicInfo(), "strMediaMid"));
            String url = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=" + enc(mid)
                    + "&format=json&nobase64=1&g_tk=5381&loginUin=0&hostUin=0&platform=yqq&inCharset=utf8&outCharset=utf-8";
            String body = httpGet(url, Map.of("Referer", "https://y.qq.com/", "User-Agent", "Mozilla/5.0"));
            JsonObject root = JsonUtil.object(body);
            String lyric = cleanEntities(JsonUtil.str(root, "lyric"));
            if (!lyric.contains("[")) lyric = decodeBase64Text(lyric);
            String trans = cleanEntities(JsonUtil.str(root, "trans"));
            if (!trans.contains("[")) trans = decodeBase64Text(trans);
            return merge(lyric, trans);
        } catch (Throwable t) { return ""; }
    }

    private static String kw(TrackRecord track) {
        String id = JsonUtil.str(track.oldMusicInfo(), "songmid");
        try {
            byte[] raw = httpGetBytes("http://mlyric.kuwo.cn/mobi.s?f=web&type=lyric&lrcx=0&rid=" + enc(id) + "&encode=utf8",
                    Map.of("Referer", "https://www.kuwo.cn/", "User-Agent", "Mozilla/5.0"));
            String prefix = new String(raw, 0, Math.min(raw.length, 10), StandardCharsets.US_ASCII).toLowerCase(Locale.ROOT);
            if (prefix.startsWith("tp=content")) {
                int marker = indexOf(raw, new byte[]{13, 10, 13, 10});
                if (marker >= 0 && marker + 4 < raw.length) {
                    String inflated = inflate(raw, marker + 4);
                    if (!inflated.isBlank()) return normalize(inflated);
                }
            }
        } catch (Throwable ignored) { }
        try {
            String body = httpGet("https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + enc(id),
                    Map.of("Referer", "https://www.kuwo.cn/", "User-Agent", "Mozilla/5.0"));
            JsonObject root = JsonUtil.object(body);
            JsonObject data = JsonUtil.obj(root, "data");
            JsonArray list = data == null ? null : JsonUtil.arr(data, "lrclist");
            if (list == null) return "";
            StringBuilder lrc = new StringBuilder();
            for (JsonElement element : list) {
                if (!element.isJsonObject()) continue;
                JsonObject row = element.getAsJsonObject();
                double seconds = -1.0;
                try { seconds = Double.parseDouble(JsonUtil.str(row, "time").trim()); }
                catch (Throwable ignored) { seconds = JsonUtil.num(row, "time", -1L); }
                String line = cleanEntities(JsonUtil.str(row, "line"));
                if (seconds >= 0) lrc.append(formatTimestamp(seconds)).append(line).append('\n');
            }
            return normalize(lrc.toString());
        } catch (Throwable t) { return ""; }
    }

    private static int indexOf(byte[] data, byte[] needle) {
        outer: for (int i = 0; i <= data.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) if (data[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    private static String inflate(byte[] data, int offset) throws Exception {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(data, offset, data.length - offset);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            while (!inflater.finished()) {
                int n = inflater.inflate(buffer);
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break;
                    continue;
                }
                out.write(buffer, 0, n);
                if (out.size() > MAX_BYTES) break;
            }
            return out.toString(StandardCharsets.UTF_8);
        } finally { inflater.end(); }
    }

    private static String kg(TrackRecord track) {
        try {
            String hash = JsonUtil.str(track.oldMusicInfo(), "hash");
            String name = track.title() + " - " + track.artist();
            long time = track.durationMs() > 0 ? track.durationMs() : TrackRecord.parseIntervalMs(JsonUtil.str(track.oldMusicInfo(), "interval"));
            String search = "http://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=" + enc(name)
                    + "&hash=" + enc(hash) + "&timelength=" + time + "&lrctxt=1";
            Map<String,String> headers = Map.of("KG-RC", "1", "KG-THash", "expand_search_manager.cpp:852736169:451",
                    "User-Agent", "KuGou2012-9020-ExpandSearchManager");
            JsonObject result = JsonUtil.object(httpGet(search, headers));
            JsonArray candidates = JsonUtil.arr(result, "candidates");
            if (candidates == null) return "";
            for (JsonElement element : candidates) {
                if (!element.isJsonObject()) continue;
                JsonObject c = element.getAsJsonObject();
                String id = JsonUtil.str(c, "id");
                String access = JsonUtil.str(c, "accesskey");
                if (id.isBlank() || access.isBlank()) continue;
                String url = "http://lyrics.kugou.com/download?ver=1&client=pc&id=" + enc(id)
                        + "&accesskey=" + enc(access) + "&fmt=lrc&charset=utf8";
                try {
                    JsonObject download = JsonUtil.object(httpGet(url, headers));
                    String content = JsonUtil.str(download, "content");
                    String lyric = decodeBase64Text(content);
                    if (!lyric.isBlank() && lyric.contains("[")) return normalize(lyric);
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    private static String mg(TrackRecord track) {
        try {
            String url = JsonUtil.str(track.oldMusicInfo(), "lrcUrl");
            if (url.isBlank()) return "";
            String body = httpGet(url, Map.of("Referer", "https://music.migu.cn/", "User-Agent", "Mozilla/5.0"));
            return parseLyricPayload(body);
        } catch (Throwable t) { return ""; }
    }

    static String merge(String lyric, String translation) {
        String base = normalize(lyric);
        String trans = normalize(translation);
        if (base.isBlank()) return "";
        if (trans.isBlank()) return base;
        Map<String, String> translations = new LinkedHashMap<>();
        for (String line : trans.split("\\R")) {
            Matcher matcher = LTE_TAG.matcher(line);
            if (!matcher.find()) continue;
            String time = matcher.group(1).replace(':', '.');
            String text = LTE_TAG.matcher(line.replaceFirst("^\\[[^]]+]", "")).replaceAll("").trim();
            if (!text.isEmpty()) translations.put(time, text);
        }
        if (translations.isEmpty()) return base;
        StringBuilder out = new StringBuilder();
        for (String line : base.split("\\R")) {
            Matcher matcher = LTE_TAG.matcher(line);
            if (matcher.find()) {
                String time = matcher.group(1).replace(':', '.');
                String extra = translations.get(time);
                if (extra != null && !extra.isBlank()) {
                    String tag = matcher.group(0);
                    out.append(line).append("\n");
                    out.append(tag).append(extra).append("\n");
                    continue;
                }
            }
            out.append(line).append('\n');
        }
        return out.toString().trim();
    }

    private static String normalize(String value) {
        if (value == null) return "";
        String text = cleanEntities(value).replace("\r\n", "\n").replace('\r', '\n').trim();
        return text;
    }

    private static String cleanEntities(String text) {
        if (text == null) return "";
        return text.replace("&apos;", "'").replace("&quot;", "\"").replace("&amp;", "&")
                .replace("&#39;", "'").replace("&#40;", "(").replace("&#41;", ")");
    }

    private static String decodeBase64Text(String value) {
        if (value == null || value.isBlank()) return "";
        try { return new String(Base64.getDecoder().decode(value.trim()), StandardCharsets.UTF_8); }
        catch (Throwable ignored) { return ""; }
    }

    private static String formatTimestamp(double seconds) {
        long totalCentis = Math.max(0L, Math.round(seconds * 100.0));
        long minutes = totalCentis / 6000L;
        long secs = (totalCentis % 6000L) / 100L;
        long centis = totalCentis % 100L;
        return String.format(Locale.ROOT, "[%02d:%02d.%02d]", minutes, secs, centis);
    }

    private static String httpGet(String url, Map<String,String> headers) throws Exception {
        URI uri = URI.create(url);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) return "";
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(12000);
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        if (headers != null) for (var e : headers.entrySet()) connection.setRequestProperty(e.getKey(), e.getValue());
        int status = connection.getResponseCode();
        if (status < 200 || status >= 300) { connection.disconnect(); return ""; }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = connection.getInputStream()) {
            byte[] buffer = new byte[16 * 1024]; int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                if (out.size() > MAX_BYTES) break;
            }
        } finally { connection.disconnect(); }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static byte[] httpGetBytes(String url, Map<String,String> headers) throws Exception {
        URI uri = URI.create(url);
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(12000);
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        if (headers != null) for (var e : headers.entrySet()) connection.setRequestProperty(e.getKey(), e.getValue());
        int status = connection.getResponseCode();
        if (status < 200 || status >= 300) { connection.disconnect(); return new byte[0]; }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = connection.getInputStream()) {
            byte[] buffer = new byte[16 * 1024]; int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                if (out.size() > MAX_BYTES) break;
            }
        } finally { connection.disconnect(); }
        return out.toByteArray();
    }
    private static void writeCache(Path file, String lyric) {
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, lyric, StandardCharsets.UTF_8);
            try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (Throwable ignored) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
        } catch (Throwable ignored) { }
    }

    private static Path cacheFile(String id) { return PluginPaths.dataDir().resolve("lyrics-v2").resolve(id + ".lrc"); }

    private static Path sibling(Path audio, String extension) {
        String name = audio.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return audio.resolveSibling(base + extension);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) if (value != null && !value.isBlank()) return value;
        return "";
    }

    private static String enc(String value) { return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8); }
}
