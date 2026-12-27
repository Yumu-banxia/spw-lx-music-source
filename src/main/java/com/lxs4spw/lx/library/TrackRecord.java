package com.lxs4spw.lx.library;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.JsonUtil;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/** LX 曲目映射。保留自定义源协议要求的旧版 musicInfo，并记录本地下载文件。 */
public record TrackRecord(
        String id,
        String platform,
        String title,
        String artist,
        String album,
        long durationMs,
        String picUrl,
        JsonObject oldMusicInfo,
        String localPath,
        String downloadedQuality) {

    public TrackRecord {
        platform = platform == null ? "" : platform.trim().toLowerCase();
        title = text(title, "未知曲目");
        artist = text(artist, "未知艺术家");
        album = text(album, "未知专辑");
        picUrl = picUrl == null ? "" : picUrl.trim();
        durationMs = Math.max(0L, durationMs);
        oldMusicInfo = oldMusicInfo == null ? new JsonObject() : oldMusicInfo.deepCopy();
        localPath = localPath == null ? "" : localPath.trim();
        downloadedQuality = downloadedQuality == null ? "" : downloadedQuality.trim();
    }

    /** 兼容旧调用点的八参数构造器。 */
    public TrackRecord(String id, String platform, String title, String artist, String album,
                       long durationMs, String picUrl, JsonObject oldMusicInfo) {
        this(id, platform, title, artist, album, durationMs, picUrl, oldMusicInfo, "", "");
    }

    public static TrackRecord fromOldMusicInfo(JsonObject oldInfo) {
        if (oldInfo == null) throw new IllegalArgumentException("缺少 musicInfo");
        String platform = JsonUtil.str(oldInfo, "source").trim().toLowerCase();
        String localFile = JsonUtil.str(oldInfo, "filePath");
        if (!CatalogPlatforms.isSupported(platform) && !("local".equals(platform) && !localFile.isBlank())) {
            throw new IllegalArgumentException("不支持的平台：" + platform);
        }
        String title = JsonUtil.str(oldInfo, "name");
        String artist = JsonUtil.str(oldInfo, "singer");
        String album = JsonUtil.str(oldInfo, "albumName");
        long durationMs = parseIntervalMs(JsonUtil.str(oldInfo, "interval"));
        String picUrl = JsonUtil.str(oldInfo, "img");
        String platformKey = "local".equals(platform) ? localFile : firstNonBlank(
                JsonUtil.str(oldInfo, "songmid"),
                JsonUtil.str(oldInfo, "hash"),
                JsonUtil.str(oldInfo, "copyrightId"));
        String stableKey = platform + "\u0000" + platformKey + "\u0000" + title + "\u0000" + artist;
        return new TrackRecord(shortHash(stableKey), platform, title, artist, album, durationMs, picUrl,
                oldInfo, "local".equals(platform) ? localFile : "", "");
    }

    public static TrackRecord fromNewMusicInfo(JsonObject newInfo) {
        if (newInfo == null) throw new IllegalArgumentException("缺少 new musicInfo");
        return fromOldMusicInfo(oldFromNew(newInfo));
    }

    public static JsonObject oldFromNew(JsonObject newInfo) {
        JsonObject meta = JsonUtil.obj(newInfo, "meta");
        if (meta == null) throw new IllegalArgumentException("new musicInfo 缺少 meta");
        String source = JsonUtil.str(newInfo, "source").trim().toLowerCase();
        JsonObject old = new JsonObject();
        old.addProperty("name", JsonUtil.str(newInfo, "name"));
        old.addProperty("singer", JsonUtil.str(newInfo, "singer"));
        old.addProperty("source", source);
        old.addProperty("songmid", JsonUtil.str(meta, "songId"));
        old.addProperty("interval", JsonUtil.str(newInfo, "interval"));
        old.addProperty("albumName", JsonUtil.str(meta, "albumName"));
        old.addProperty("img", JsonUtil.str(meta, "picUrl"));
        old.addProperty("albumId", JsonUtil.str(meta, "albumId"));
        if ("local".equals(source)) {
            old.addProperty("filePath", JsonUtil.str(meta, "filePath"));
            old.addProperty("ext", JsonUtil.str(meta, "ext"));
            old.add("types", new JsonArray());
            old.add("_types", new JsonObject());
            return old;
        }
        JsonObject qualities = normalizeQualities(JsonUtil.obj(meta, "_qualitys"));
        old.add("types", normalizedTypes(JsonUtil.arr(meta, "qualitys"), qualities));
        old.add("_types", qualities);
        switch (source) {
            case "kg" -> {
                copy(meta, old, "hash");
                copy(meta, old, "albumAudioId");
            }
            case "tx" -> {
                copy(meta, old, "strMediaMid");
                copy(meta, old, "albumMid");
                copy(meta, old, "id");
            }
            case "mg" -> {
                copy(meta, old, "copyrightId");
                copy(meta, old, "lrcUrl");
                copy(meta, old, "mrcUrl");
                copy(meta, old, "trcUrl");
            }
            default -> { }
        }
        return old;
    }

    public TrackRecord withPicUrl(String url) {
        return new TrackRecord(id, platform, title, artist, album, durationMs,
                url == null ? "" : url.trim(), oldMusicInfo, localPath, downloadedQuality);
    }
    public TrackRecord withLocalPath(String path, String quality) {
        return new TrackRecord(id, platform, title, artist, album, durationMs, picUrl, oldMusicInfo,
                path == null ? "" : path, quality == null ? "" : quality);
    }

    public TrackRecord clearLocalPath() {
        return new TrackRecord(id, platform, title, artist, album, durationMs, picUrl, oldMusicInfo, "", "");
    }

    public boolean locallyStored() {
        return !localPath.isBlank();
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("platform", platform);
        o.addProperty("title", title);
        o.addProperty("artist", artist);
        o.addProperty("album", album);
        o.addProperty("durationMs", durationMs);
        o.addProperty("picUrl", picUrl);
        o.add("oldMusicInfo", oldMusicInfo.deepCopy());
        if (!localPath.isBlank()) o.addProperty("localPath", localPath);
        if (!downloadedQuality.isBlank()) o.addProperty("downloadedQuality", downloadedQuality);
        return o;
    }

    public static TrackRecord fromJson(JsonObject o) {
        JsonObject old = JsonUtil.obj(o, "oldMusicInfo");
        return new TrackRecord(
                JsonUtil.str(o, "id"), JsonUtil.str(o, "platform"), JsonUtil.str(o, "title"),
                JsonUtil.str(o, "artist"), JsonUtil.str(o, "album"), JsonUtil.num(o, "durationMs"),
                JsonUtil.str(o, "picUrl"), old == null ? new JsonObject() : old,
                JsonUtil.str(o, "localPath"), JsonUtil.str(o, "downloadedQuality"));
    }

    public JsonObject qualityMap() {
        JsonObject map = JsonUtil.obj(oldMusicInfo, "_types");
        return map == null ? new JsonObject() : map;
    }

    public String firstPlatformKey() {
        return firstNonBlank(JsonUtil.str(oldMusicInfo, "songmid"), JsonUtil.str(oldMusicInfo, "hash"),
                JsonUtil.str(oldMusicInfo, "copyrightId"), localPath);
    }

    public String normalizedLocalPath() {
        if (localPath.isBlank()) return "";
        try { return Path.of(localPath).toAbsolutePath().normalize().toString(); }
        catch (Throwable ignored) { return localPath; }
    }

    public static JsonObject normalizeQualities(JsonObject input) {
        JsonObject out = input == null ? new JsonObject() : input.deepCopy();
        if (out.has("flac32bit") && !out.has("flac24bit")) {
            out.add("flac24bit", out.get("flac32bit").deepCopy());
            out.remove("flac32bit");
        }
        return out;
    }

    private static JsonArray normalizedTypes(JsonArray input, JsonObject qualityMap) {
        JsonArray out = new JsonArray();
        if (input != null) {
            for (var element : input) {
                if (!element.isJsonObject()) continue;
                JsonObject q = element.getAsJsonObject().deepCopy();
                if ("flac32bit".equals(JsonUtil.str(q, "type"))) q.addProperty("type", "flac24bit");
                out.add(q);
            }
        }
        if (out.isEmpty()) {
            for (String key : qualityMap.keySet()) {
                JsonObject q = new JsonObject();
                q.addProperty("type", key);
                JsonObject value = JsonUtil.obj(qualityMap, key);
                q.addProperty("size", value == null ? "" : JsonUtil.str(value, "size"));
                out.add(q);
            }
        }
        return out;
    }

    private static void copy(JsonObject from, JsonObject to, String key) {
        if (from.has(key) && !from.get(key).isJsonNull()) to.add(key, from.get(key).deepCopy());
    }

    public static String shortHash(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 12);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static long parseIntervalMs(String interval) {
        if (interval == null || interval.isBlank()) return 0L;
        String[] parts = interval.trim().split(":");
        try {
            long seconds = 0;
            for (String part : parts) seconds = seconds * 60 + Long.parseLong(part.trim());
            return Math.max(0L, seconds * 1000L);
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }

    public static String formatInterval(long durationMs) {
        if (durationMs <= 0) return "00:00";
        long seconds = durationMs / 1000L;
        return String.format("%02d:%02d", seconds / 60L, seconds % 60L);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v;
        return "";
    }

    private static String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
