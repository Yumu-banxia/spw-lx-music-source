package com.lxs4spw.lx.library;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.JsonUtil;
import com.lxs4spw.lx.core.PluginPaths;
import com.lxs4spw.lx.host.CoverDiagnostics;
import com.lxs4spw.lx.host.HostCompatibility;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import static com.lxs4spw.lx.host.CoverDiagnostics.Event.*;

/** 为歌曲列表行下载并缓存平台封面，最多保留 100 张。 */
public final class CoverService {
    private static final int MAX_BYTES = 6 * 1024 * 1024;
    private static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;

    private CoverService() {}

    public static byte[] coverForTrack(String trackId) {
        CoverDiagnostics diagnostics = HostCompatibility.covers();
        diagnostics.count(REQUEST);
        TrackRecord track = TrackStore.get(trackId);
        if (track == null) {
            diagnostics.count(UNKNOWN);
            return null;
        }
        String resolved = resolve(track, diagnostics);
        if (resolved.isBlank()) {
            diagnostics.count(NO_URL);
            return null;
        }
        if (!resolved.equals(track.picUrl())) {
            TrackStore.updatePicUrl(track.id(), resolved);
            track = track.withPicUrl(resolved);
        }
        Path dir = PluginPaths.dataDir().resolve("covers");
        Path file = dir.resolve(track.id() + ".img");
        try {
            if (Files.isRegularFile(file) && Files.size(file) > 0
                    && System.currentTimeMillis() - Files.getLastModifiedTime(file).toMillis() < MAX_AGE_MS) {
                byte[] cached = Files.readAllBytes(file);
                if (isImage(cached)) {
                    diagnostics.count(CACHE);
                    return cached;
                }
                diagnostics.count(CACHE_ERROR);
            }
        } catch (Throwable t) {
            diagnostics.failure(CACHE_ERROR, t);
        }
        byte[] bytes;
        try {
            bytes = download(track.picUrl(), track.platform(), diagnostics);
            if (!isImage(bytes)) {
                diagnostics.count(bytes == null ? DOWNLOAD_ERROR : INVALID_IMAGE);
                return null;
            }
            diagnostics.count(DOWNLOADED);
        } catch (Throwable t) {
            diagnostics.failure(DOWNLOAD_ERROR, t);
            return null;
        }
        try {
            Files.createDirectories(dir);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, bytes);
            try { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (Throwable ignored) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
            return bytes;
        } catch (Throwable t) {
            diagnostics.failure(SAVE_ERROR, t);
            return null;
        }
    }

    /** 平台列表有时只返回相对图片路径；统一解析为可直接下载的地址。 */
    public static String normalize(String url, String platform) {
        String value = url == null ? "" : url.trim();
        if (value.isEmpty()) return "";
        value = value.replace("{size}", "500");
        if (value.startsWith("//")) value = "https:" + value;
        if ("kw".equals(platform) && !value.startsWith("http")) {
            return "https://img1.kuwo.cn/star/albumcover/" + value;
        }
        if ("kg".equals(platform) && !value.startsWith("http")) {
            return "http://imge.kugou.com/stdmusic/500/" + value;
        }
        if ("mg".equals(platform) && !value.startsWith("http")) {
            return "https://d.musicapp.migu.cn" + value;
        }
        return value;
    }

    private static String resolve(TrackRecord track, CoverDiagnostics diagnostics) {
        String direct = normalize(track.picUrl(), track.platform());
        if (!direct.isBlank()) return direct;
        try {
            return switch (track.platform()) {
                case "wy" -> wyCover(track);
                case "kg" -> kgCover(track);
                case "kw" -> kwCover(track);
                case "tx" -> txCover(track);
                default -> "";
            };
        } catch (Throwable t) {
            diagnostics.failure(RESOLVE_ERROR, t);
            return "";
        }
    }

    private static String wyCover(TrackRecord track) throws Exception {
        String id = JsonUtil.str(track.oldMusicInfo(), "songmid");
        if (id.isBlank()) return "";
        JsonObject body = requestJson("GET", "https://music.163.com/api/song/detail?ids=" + enc("[" + id + "]"),
                null, "https://music.163.com/");
        JsonArray songs = JsonUtil.arr(body, "songs");
        if (songs == null || songs.isEmpty() || !songs.get(0).isJsonObject()) return "";
        JsonObject album = JsonUtil.obj(songs.get(0).getAsJsonObject(), "al");
        return album == null ? "" : normalize(JsonUtil.str(album, "picUrl"), "wy");
    }

    private static String kgCover(TrackRecord track) throws Exception {
        String hash = JsonUtil.str(track.oldMusicInfo(), "hash");
        if (hash.isBlank()) return "";
        JsonObject body = requestJson("GET", "https://wwwapi.kugou.com/yy/index.php?r=play/getdata&hash=" + enc(hash),
                null, "https://www.kugou.com/");
        JsonObject data = JsonUtil.obj(body, "data");
        if (data == null) return "";
        return normalize(first(JsonUtil.str(data, "img"), JsonUtil.str(data, "album_img")), "kg");
    }

    private static String kwCover(TrackRecord track) throws Exception {
        String id = JsonUtil.str(track.oldMusicInfo(), "songmid");
        if (id.isBlank()) return "";
        JsonObject body = requestJson("GET", "https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + enc(id),
                null, "https://m.kuwo.cn/");
        JsonObject data = JsonUtil.obj(body, "data");
        JsonObject info = data == null ? null : JsonUtil.obj(data, "songinfo");
        String cover = info == null ? "" : first(JsonUtil.str(info, "pic"), JsonUtil.str(info, "web_albumpic_short"));
        return normalize(cover, "kw");
    }

    private static String txCover(TrackRecord track) {
        String albumMid = JsonUtil.str(track.oldMusicInfo(), "albumMid");
        if (albumMid.isBlank()) albumMid = JsonUtil.str(track.oldMusicInfo(), "albumId");
        return albumMid.isBlank() ? "" : "https://y.gtimg.cn/music/photo_new/T002R500x500M000" + albumMid + ".jpg";
    }

    private static String first(String a, String b) {
        return a == null || a.isBlank() ? (b == null ? "" : b) : a;
    }

    private static JsonObject requestJson(String method, String url, String form, String referer) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(10000);
        connection.setRequestMethod(method);
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        connection.setRequestProperty("Referer", referer);
        if (form != null) {
            byte[] bytes = form.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(bytes.length);
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (var out = connection.getOutputStream()) { out.write(bytes); }
        }
        int status = connection.getResponseCode();
        if (status < 200 || status >= 300) throw new IllegalStateException("HTTP " + status);
        try (InputStream in = connection.getInputStream()) {
            String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            return JsonUtil.object(text);
        } finally {
            connection.disconnect();
        }
    }

    private static String enc(String text) {
        return java.net.URLEncoder.encode(text, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }
    private static byte[] download(String url, String platform, CoverDiagnostics diagnostics) throws Exception {
        URI uri = URI.create(url);
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null) {
            return null;
        }
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(10000);
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        connection.setRequestProperty("Accept", "image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8,*/*;q=0.5");
        connection.setRequestProperty("Referer", switch (platform) {
            case "wy" -> "https://music.163.com/";
            case "tx" -> "https://y.qq.com/";
            case "mg" -> "https://music.migu.cn/";
            case "kg" -> "https://www.kugou.com/";
            case "kw" -> "https://www.kuwo.cn/";
            default -> "https://github.com/";
        });
        int status = connection.getResponseCode();
        diagnostics.downloadStatus(status);
        if (status < 200 || status >= 300) return null;
        int length = connection.getContentLength();
        if (length > MAX_BYTES) return null;
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, length > 0 ? length : 8192));
        try (InputStream in = connection.getInputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                if (out.size() > MAX_BYTES) return null;
            }
        } finally {
            connection.disconnect();
        }
        return out.toByteArray();
    }

    private static boolean isImage(byte[] bytes) {
        if (bytes == null || bytes.length < 4) return false;
        if ((bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8) return true;
        if ((bytes[0] & 0xff) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47) return true;
        if (bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') return true;
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') return true;
        return false;
    }
}
