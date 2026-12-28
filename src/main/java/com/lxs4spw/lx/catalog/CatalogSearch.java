package com.lxs4spw.lx.catalog;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.JsonUtil;
import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.library.CatalogPlatforms;
import com.lxs4spw.lx.library.TrackRecord;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 五个 LX Music 平台的最小目录搜索实现，只负责生成 {@code oldMusicInfo}。 */
public final class CatalogSearch {
    private static final String TAG = "catalog";
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final Pattern KW_INFO = Pattern.compile("level:(\\w+),bitrate:(\\d+),format:(\\w+),size:([\\w.]+)");

    private CatalogSearch() {}

    public static List<TrackRecord> search(String platform, String query, int limit) throws Exception {
        if (query == null || query.isBlank()) throw new IllegalArgumentException("搜索词为空");
        int safeLimit = Math.max(1, Math.min(limit, 50));
        List<JsonObject> old = switch (platform) {
            case "kw" -> kw(query, safeLimit);
            case "kg" -> kg(query, safeLimit);
            case "tx" -> tx(query, safeLimit);
            case "wy" -> wy(query, safeLimit);
            case "mg" -> mg(query, safeLimit);
            default -> throw new IllegalArgumentException("不支持的平台：" + platform);
        };
        List<TrackRecord> tracks = new ArrayList<>();
        for (JsonObject info : old) {
            try {
                tracks.add(TrackRecord.fromOldMusicInfo(info));
            } catch (Throwable t) {
                Log.d(TAG, "跳过无效 " + platform + " 搜索结果：" + t);
            }
        }
        Log.i(TAG, platform + " 搜索「" + query + "」得到 " + tracks.size() + " 首");
        return List.copyOf(tracks);
    }

    // ------------------------------------------------------------------ 酷我

    private static List<JsonObject> kw(String query, int limit) throws Exception {
        String url = "http://search.kuwo.cn/r.s?client=kt&all=" + enc(query)
                + "&pn=0&rn=" + limit
                + "&uid=794762570&ver=kwplayer_ar_9.2.2.1&vipver=1&show_copyright_off=1"
                + "&newver=1&ft=music&cluster=0&strategy=2012&encoding=utf8&rformat=json&vermerge=1&mobi=1&issubtitle=1";
        JsonObject body = requestJson("GET", url, null, Map.of("Referer", "http://www.kuwo.cn/"));
        JsonArray list = JsonUtil.arr(body, "abslist");
        List<JsonObject> out = new ArrayList<>();
        if (list == null) return out;
        for (JsonElement el : list) {
            if (!el.isJsonObject()) continue;
            JsonObject item = el.getAsJsonObject();
            String musicRid = JsonUtil.str(item, "MUSICRID");
            String songmid = musicRid.replace("MUSIC_", "").trim();
            String nminfo = JsonUtil.str(item, "N_MINFO");
            if (nminfo.isBlank()) continue;
            String[] qualities = parseKwQuality(nminfo);
            JsonObject o = base("kw", decodeName(JsonUtil.str(item, "SONGNAME")),
                    formatSinger(decodeName(JsonUtil.str(item, "ARTIST"))),
                    decodeName(JsonUtil.str(item, "ALBUM")),
                    formatTime(JsonUtil.num(item, "DURATION")),
                    kwCover(JsonUtil.str(item, "web_albumpic_short")));
            o.addProperty("songmid", songmid);
            o.addProperty("albumId", decodeName(JsonUtil.str(item, "ALBUMID")));
            addQualities(o, qualities, null);
            out.add(o);
        }
        return out;
    }

    private static String[] parseKwQuality(String text) {
        List<String> ordered = new ArrayList<>();
        for (String token : text.split(";")) {
            Matcher m = KW_INFO.matcher(token);
            if (!m.find()) continue;
            String q = switch (m.group(2)) {
                case "4000" -> "flac24bit";
                case "2000" -> "flac";
                case "320" -> "320k";
                case "128" -> "128k";
                default -> null;
            };
            if (q != null && !ordered.contains(q)) ordered.add(q);
        }
        return ordered.toArray(String[]::new);
    }

    // ------------------------------------------------------------------ 酷狗

    private static List<JsonObject> kg(String query, int limit) throws Exception {
        String url = "http://songsearch.kugou.com/song_search_v2?platform=AndroidFilter&iscorrection=1&keyword="
                + enc(query) + "&hifiquality=0&pagesize=" + limit + "&PrivilegeFilter=0&page=1";
        JsonObject body = requestJson("GET", url, null, Map.of("Referer", "https://www.kugou.com/"));
        JsonObject data = JsonUtil.obj(body, "data");
        JsonArray list = data == null ? null : JsonUtil.arr(data, "lists");
        List<JsonObject> out = new ArrayList<>();
        if (list == null) return out;
        for (JsonElement el : list) {
            if (!el.isJsonObject()) continue;
            JsonObject item = el.getAsJsonObject();
            addKgItem(out, item);
            JsonArray groups = JsonUtil.arr(item, "Grp");
            if (groups != null) for (JsonElement group : groups) if (group.isJsonObject()) addKgItem(out, group.getAsJsonObject());
        }
        return out;
    }

    private static void addKgItem(List<JsonObject> out, JsonObject item) {
        String filehash = JsonUtil.str(item, "FileHash");
        String songmid = JsonUtil.str(item, "Audioid");
        if (filehash.isBlank() || songmid.isBlank()) return;
        String songName = JsonUtil.str(item, "OriSongName");
        String suffix = JsonUtil.str(item, "Suffix");
        if (!suffix.isBlank()) songName += " " + suffix;
        JsonObject o = base("kg", decodeName(songName), formatSinger(decodeName(kgArtistText(item))),
                decodeName(JsonUtil.str(item, "AlbumName")), formatTime(JsonUtil.num(item, "Duration")),
                kgCover(JsonUtil.str(item, "Image")));
        o.addProperty("songmid", songmid);
        o.addProperty("albumId", JsonUtil.str(item, "AlbumID"));
        o.addProperty("hash", filehash);
        o.addProperty("albumAudioId", JsonUtil.str(item, "MixSongID"));
        List<Quality> qs = new ArrayList<>();
        if (JsonUtil.num(item, "FileSize") != 0) qs.add(new Quality("128k", JsonUtil.str(item, "FileHash"), formatSize(JsonUtil.num(item, "FileSize"))));
        if (JsonUtil.num(item, "HQFileSize") != 0) qs.add(new Quality("320k", JsonUtil.str(item, "HQFileHash"), formatSize(JsonUtil.num(item, "HQFileSize"))));
        if (JsonUtil.num(item, "SQFileSize") != 0) qs.add(new Quality("flac", JsonUtil.str(item, "SQFileHash"), formatSize(JsonUtil.num(item, "SQFileSize"))));
        if (JsonUtil.num(item, "ResFileSize") != 0) qs.add(new Quality("flac24bit", JsonUtil.str(item, "ResFileHash"), formatSize(JsonUtil.num(item, "ResFileSize"))));
        addQualities(o, qs.stream().map(Quality::type).toArray(String[]::new), qs);
        out.add(o);
    }

    // ------------------------------------------------------------------ QQ 音乐

    private static List<JsonObject> tx(String query, int limit) throws Exception {
        String url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=" + enc(query)
                + "&format=json&p=1&n=" + limit + "&cr=1&new_json=1";
        JsonObject body = requestJson("GET", url, null, Map.of(
                "Referer", "https://y.qq.com/", "User-Agent", "Mozilla/5.0"));
        JsonObject data = JsonUtil.obj(body, "data");
        JsonObject song = data == null ? null : JsonUtil.obj(data, "song");
        JsonArray list = song == null ? null : JsonUtil.arr(song, "list");
        List<JsonObject> out = new ArrayList<>();
        if (list == null) return out;
        for (JsonElement el : list) {
            if (!el.isJsonObject()) continue;
            JsonObject item = el.getAsJsonObject();
            JsonObject file = JsonUtil.obj(item, "file");
            if (file == null) continue;
            String mediaMid = JsonUtil.str(file, "media_mid");
            String songmid = JsonUtil.str(item, "mid");
            if (mediaMid.isBlank() || songmid.isBlank()) continue;
            JsonObject album = JsonUtil.obj(item, "album");
            String albumName = album == null ? "" : JsonUtil.str(album, "name");
            String albumMid = album == null ? "" : JsonUtil.str(album, "mid");
            String artist = formatTxSingers(JsonUtil.arr(item, "singer"));
            String pic = albumMid.isBlank()
                    ? (firstSingerMid(item) == null ? "" : "https://y.gtimg.cn/music/photo_new/T001R500x500M000" + firstSingerMid(item) + ".jpg")
                    : "https://y.gtimg.cn/music/photo_new/T002R500x500M000" + albumMid + ".jpg";
            JsonObject o = base("tx", JsonUtil.str(item, "title"), artist, albumName,
                    formatTime(JsonUtil.num(item, "interval")), pic.isBlank() ? null : pic);
            o.addProperty("songmid", songmid);
            o.addProperty("songId", JsonUtil.num(item, "id"));
            o.addProperty("strMediaMid", mediaMid);
            o.addProperty("albumId", albumMid);
            o.addProperty("albumMid", albumMid);
            List<Quality> qs = new ArrayList<>();
            if (JsonUtil.num(file, "size_128mp3") > 0) qs.add(new Quality("128k", null, formatSize(JsonUtil.num(file, "size_128mp3"))));
            if (JsonUtil.num(file, "size_320mp3") > 0) qs.add(new Quality("320k", null, formatSize(JsonUtil.num(file, "size_320mp3"))));
            if (JsonUtil.num(file, "size_flac") > 0) qs.add(new Quality("flac", null, formatSize(JsonUtil.num(file, "size_flac"))));
            if (JsonUtil.num(file, "size_hires") > 0) qs.add(new Quality("flac24bit", null, formatSize(JsonUtil.num(file, "size_hires"))));
            addQualities(o, qs.stream().map(Quality::type).toArray(String[]::new), qs);
            out.add(o);
        }
        return out;
    }

    // ------------------------------------------------------------------ 网易云

    private static List<JsonObject> wy(String query, int limit) throws Exception {
        String form = "s=" + enc(query) + "&type=1&limit=" + limit + "&total=true&offset=0";
        JsonObject body = requestJson("POST", "https://music.163.com/api/cloudsearch/pc", form != null ? form : null,
                Map.of("Referer", "https://music.163.com/", "Content-Type", "application/x-www-form-urlencoded"));
        JsonObject result = JsonUtil.obj(body, "result");
        JsonArray list = result == null ? null : JsonUtil.arr(result, "songs");
        List<JsonObject> out = new ArrayList<>();
        if (list == null) return out;
        for (JsonElement el : list) {
            if (!el.isJsonObject()) continue;
            JsonObject item = el.getAsJsonObject();
            JsonObject album = JsonUtil.obj(item, "album");
            String albumName = album == null ? "" : JsonUtil.str(album, "name");
            String pic = album == null ? "" : JsonUtil.str(album, "picUrl");
            String artists = formatWySingers(JsonUtil.arr(item, "ar"));
            if (artists.isBlank()) artists = formatWySingers(JsonUtil.arr(item, "artists"));
            long durationMs = JsonUtil.num(item, "dt");
            if (durationMs == 0) durationMs = JsonUtil.num(item, "duration");
            JsonObject o = base("wy", JsonUtil.str(item, "name"), artists, albumName,
                    formatTime(durationMs / 1000L), pic.isBlank() ? null : pic);
            o.addProperty("songmid", JsonUtil.num(item, "id"));
            if (album != null) o.addProperty("albumId", JsonUtil.num(album, "id"));
            List<Quality> qs = new ArrayList<>();
            JsonObject privilege = JsonUtil.obj(item, "privilege");
            if (hasSize(item, "hr")) qs.add(new Quality("flac24bit", null, formatSize(sizeOf(item, "hr"))));
            if (hasSize(item, "sq")) qs.add(new Quality("flac", null, formatSize(sizeOf(item, "sq"))));
            if (hasSize(item, "h")) qs.add(new Quality("320k", null, formatSize(sizeOf(item, "h"))));
            if (hasSize(item, "l")) qs.add(new Quality("128k", null, formatSize(sizeOf(item, "l"))));
            addQualities(o, qs.stream().map(Quality::type).toArray(String[]::new), qs);
            out.add(o);
        }
        return out;
    }

    private static long sizeOf(JsonObject item, String key) {
        JsonObject q = JsonUtil.obj(item, key);
        return q == null ? 0L : JsonUtil.num(q, "size");
    }
    private static boolean hasSize(JsonObject item, String key) { return sizeOf(item, key) > 0; }

    // ------------------------------------------------------------------ 咪咕

    private static List<JsonObject> mg(String query, int limit) throws Exception {
        String time = String.valueOf(System.currentTimeMillis());
        String device = "963B7AA0D21511ED807EE5846EC87D20";
        String sign = md5(query + "6cdc72a439cef99a3418d2a78aa28c73"
                + "yyapp2d16148780a1dcc7408e06336b98cfd50" + device + time);
        String sw = "{\"song\":1,\"album\":0,\"singer\":0,\"tagSong\":1,\"mvSong\":0,\"bestShow\":1,\"songlist\":0,\"lyricSong\":0}";
        String url = "https://jadeite.migu.cn/music_search/v3/search/searchAll?isCorrect=0&isCopyright=1&searchSwitch="
                + enc(sw) + "&pageSize=" + limit + "&text=" + enc(query) + "&pageNo=1&sort=0&sid=USS";
        JsonObject body = requestJson("GET", url, null, Map.of(
                "uiVersion", "A_music_3.6.1",
                "deviceId", device,
                "timestamp", time,
                "sign", sign,
                "channel", "0146921",
                "User-Agent", "Mozilla/5.0 (Linux; U; Android 11.0.0; zh-cn; MI 11 Build/OPR1.170623.032) AppleWebKit/534.30 (KHTML, like Gecko) Version/4.0 Mobile Safari/534.30"));
        if (!"000000".equals(JsonUtil.str(body, "code"))) {
            throw new IllegalStateException("咪咕搜索失败：" + JsonUtil.str(body, "info", "未知错误"));
        }
        JsonObject result = JsonUtil.obj(body, "songResultData");
        JsonArray outer = result == null ? null : JsonUtil.arr(result, "resultList");
        List<JsonObject> out = new ArrayList<>();
        if (outer == null) return out;
        for (JsonElement wrapper : outer) {
            if (wrapper.isJsonArray()) {
                for (JsonElement inner : wrapper.getAsJsonArray()) if (inner.isJsonObject()) addMgItem(out, inner.getAsJsonObject());
            } else if (wrapper.isJsonObject()) addMgItem(out, wrapper.getAsJsonObject());
        }
        return out;
    }

    private static void addMgItem(List<JsonObject> out, JsonObject item) {
        String songId = JsonUtil.str(item, "songId");
        String copyrightId = JsonUtil.str(item, "copyrightId");
        if (songId.isBlank() || copyrightId.isBlank()) return;
        String img = firstNonBlank(JsonUtil.str(item, "img3"), JsonUtil.str(item, "img2"), JsonUtil.str(item, "img1"));
        if (!img.isBlank() && !img.startsWith("http")) img = "http://d.musicapp.migu.cn" + img;
        String mgName = firstNonBlank(JsonUtil.str(item, "name"), JsonUtil.str(item, "songName"));
        JsonObject o = base("mg", mgName, formatMgSingers(JsonUtil.arr(item, "singerList")),
                JsonUtil.str(item, "album"), formatTime(JsonUtil.num(item, "duration")),
                img.isBlank() ? null : img);
        o.addProperty("songmid", songId);
        o.addProperty("copyrightId", copyrightId);
        o.addProperty("albumId", JsonUtil.str(item, "albumId"));
        o.addProperty("lrcUrl", JsonUtil.str(item, "lrcUrl"));
        o.addProperty("mrcUrl", JsonUtil.str(item, "mrcurl"));
        o.addProperty("trcUrl", JsonUtil.str(item, "trcUrl"));
        List<Quality> qs = new ArrayList<>();
        JsonArray formats = JsonUtil.arr(item, "audioFormats");
        if (formats != null) for (JsonElement f : formats) {
            if (!f.isJsonObject()) continue;
            JsonObject fmt = f.getAsJsonObject();
            String q = switch (JsonUtil.str(fmt, "formatType")) {
                case "PQ" -> "128k";
                case "HQ" -> "320k";
                case "SQ" -> "flac";
                case "ZQ24", "ZQ" -> "flac24bit";
                default -> null;
            };
            if (q != null) qs.add(new Quality(q, null, formatSize(JsonUtil.num(fmt, "asize"))));
        }
        addQualities(o, qs.stream().map(Quality::type).toArray(String[]::new), qs);
        out.add(o);
    }

    // ------------------------------------------------------------------ 平台歌单

    /** LX Music 平台歌单的完整目录结果。 */
    public record PlaylistResult(
            String platform,
            String sourceId,
            String name,
            String description,
            List<TrackRecord> tracks) {
        public PlaylistResult {
            platform = platform == null ? "" : platform.trim().toLowerCase();
            sourceId = sourceId == null ? "" : sourceId.trim();
            name = name == null || name.isBlank() ? "未命名平台歌单" : name.trim();
            description = description == null ? "" : description.trim();
            tracks = tracks == null ? List.of() : List.copyOf(tracks);
        }

        public String summary() {
            return CatalogPlatforms.displayName(platform) + " 歌单「" + name + "」，曲目 " + tracks.size() + " 首";
        }
    }

    private record PlaylistData(String sourceId, String name, String description, List<JsonObject> songs) {}
    private record TextResponse(String text, String finalUrl) {}

    private static final int MAX_PLAYLIST_TRACKS = 5000;
    private static final Pattern KW_PLAYLIST_ID = Pattern.compile("(?:playlist_detail|playlist)/(\\d+)");
    private static final Pattern KW_QUERY_ID = Pattern.compile("[?&](?:playlistId|id)=(\\d+)");
    private static final Pattern TX_PLAYLIST_ID = Pattern.compile("(?:playlist|playsquare)/(\\d+)");
    private static final Pattern TX_DISSTID = Pattern.compile("[?&]disstid=(\\d+)");
    private static final Pattern WY_PLAYLIST_ID = Pattern.compile("/playlist/(\\d+)");
    private static final Pattern MG_PLAYLIST_ID = Pattern.compile("(?:playlist/|playlistId=|(?:[?&])id=)(\\d+)");
    private static final Pattern KG_SPECIAL_ID = Pattern.compile("(?:special/single/|single/)(\\d+)");
    private static final Pattern KG_COLLECTION = Pattern.compile("(collection_[0-9A-Za-z]+_[0-9A-Za-z]+_[0-9A-Za-z]+_[0-9A-Za-z]+)");
    private static final Pattern HTML_TITLE = Pattern.compile("<title>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SHARE_URL = Pattern.compile("https?://[^\\s<>\"'，。；、）】)\\]]+", Pattern.CASE_INSENSITIVE);

    /**
     * 读取 LX Music 支持的平台分享歌单。input 可以是平台歌单 ID、分享链接，
     * 网易云歌单还支持 {@code 链接或ID###MUSIC_U token}。
     */
    public static PlaylistResult playlist(String platform, String input, int maxTracks) throws Exception {
        String source = platform == null ? "" : platform.trim().toLowerCase();
        String text = input == null ? "" : input.trim();
        if (text.isEmpty()) throw new IllegalArgumentException("歌单链接或歌单 ID 为空");
        if (source.isBlank() || "auto".equals(source)) source = detectPlaylistPlatform(text);
        if (!CatalogPlatforms.isSupported(source)) {
            throw new IllegalArgumentException("无法识别歌单平台，请粘贴受支持的分享链接或手动选择平台");
        }
        text = extractPlaylistInput(text, source);
        int limit = Math.max(1, Math.min(maxTracks <= 0 ? MAX_PLAYLIST_TRACKS : maxTracks, MAX_PLAYLIST_TRACKS));
        PlaylistData data = switch (source) {
            case "kw" -> kwPlaylist(text, limit);
            case "kg" -> kgPlaylist(text, limit);
            case "tx" -> txPlaylist(text, limit);
            case "wy" -> wyPlaylist(text, limit);
            case "mg" -> mgPlaylist(text, limit);
            default -> throw new IllegalArgumentException("不支持的平台：" + source);
        };
        LinkedHashMap<String, TrackRecord> tracks = new LinkedHashMap<>();
        int skipped = 0;
        for (JsonObject old : data.songs()) {
            if (tracks.size() >= limit) break;
            try {
                TrackRecord track = TrackRecord.fromOldMusicInfo(old);
                tracks.putIfAbsent(track.id(), track);
            } catch (Throwable t) {
                skipped++;
                Log.d(TAG, "跳过无效 " + source + " 平台歌单曲目：" + t);
            }
        }
        List<TrackRecord> resultTracks = List.copyOf(tracks.values());
        if (resultTracks.isEmpty()) throw new IllegalStateException("歌单中没有可用曲目");
        Log.i(TAG, source + " 平台歌单「" + data.name() + "」解析到 " + resultTracks.size() + " 首"
                + (skipped > 0 ? "，跳过 " + skipped + " 首" : ""));
        return new PlaylistResult(source, data.sourceId(), data.name(), data.description(), resultTracks);
    }
    private static PlaylistData kwPlaylist(String input, int maxTracks) throws Exception {
        String id = playlistId(input, KW_PLAYLIST_ID, KW_QUERY_ID);
        if (id.isBlank() && input.startsWith("http")) {
            TextResponse redirect = requestText("GET", input, Map.of("User-Agent", "Mozilla/5.0"));
            id = playlistId(redirect.finalUrl(), KW_PLAYLIST_ID, KW_QUERY_ID);
            if (id.isBlank()) id = playlistId(redirect.text(), KW_PLAYLIST_ID, KW_QUERY_ID);
        }
        if (id.isBlank()) throw new IllegalArgumentException("无法识别酷我歌单链接或 ID");

        List<JsonObject> songs = new ArrayList<>();
        String title = "", desc = "", pic = "", author = "";
        int total = 0;
        for (int page = 0; page < 12 && songs.size() < maxTracks; page++) {
            String url = "http://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid=" + enc(id)
                    + "&pn=" + page + "&rn=500&encode=utf8&keyset=pl2012&identity=kuwo"
                    + "&pcmp4=1&vipver=MUSIC_9.0.5.0_W1&newver=1";
            JsonObject body = requestJson("GET", url, null, Map.of("Referer", "http://www.kuwo.cn/"));
            if (!"ok".equals(JsonUtil.str(body, "result"))) {
                if (page == 0) throw new IllegalStateException("酷我歌单读取失败");
                break;
            }
            if (page == 0) {
                title = JsonUtil.str(body, "title");
                desc = JsonUtil.str(body, "info");
                pic = JsonUtil.str(body, "pic");
                author = JsonUtil.str(body, "uname");
                total = (int) Math.max(0, JsonUtil.num(body, "total"));
            }
            JsonArray list = JsonUtil.arr(body, "musiclist");
            if (list == null || list.isEmpty()) break;
            for (JsonElement el : list) {
                if (!el.isJsonObject() || songs.size() >= maxTracks) break;
                addKwPlaylistSong(songs, el.getAsJsonObject(), pic);
            }
            if (total > 0 && songs.size() >= total) break;
        }
        String description = firstNonBlank(desc, author.isBlank() ? "" : "作者：" + author);
        return new PlaylistData(id, firstNonBlank(title, "酷我歌单 " + id), description, songs);
    }

    private static void addKwPlaylistSong(List<JsonObject> out, JsonObject item, String fallbackPic) {
        String nminfo = JsonUtil.str(item, "N_MINFO");
        String songmid = JsonUtil.str(item, "MUSICRID").replace("MUSIC_", "").trim();
        if (songmid.isBlank()) songmid = JsonUtil.str(item, "id");
        if (songmid.isBlank()) return;
        String pic = firstNonBlank(kwCover(JsonUtil.str(item, "web_albumpic_short")), JsonUtil.str(item, "albumpic"),
                JsonUtil.str(item, "pic"), fallbackPic);
        JsonObject o = base("kw", decodeName(JsonUtil.str(item, "name")),
                formatSinger(decodeName(JsonUtil.str(item, "artist"))),
                decodeName(JsonUtil.str(item, "album")),
                formatTime(JsonUtil.num(item, "duration") / 1000L),
                pic.isBlank() ? null : pic);
        o.addProperty("songmid", songmid);
        o.addProperty("albumId", decodeName(JsonUtil.str(item, "albumid", JsonUtil.str(item, "albumId"))));
        addQualities(o, parseKwQuality(nminfo), null);
        out.add(o);
    }

    private static PlaylistData txPlaylist(String input, int maxTracks) throws Exception {
        String id = playlistId(input, TX_PLAYLIST_ID, TX_DISSTID);
        if (id.isBlank() && input.startsWith("http")) {
            TextResponse redirect = requestText("GET", input, Map.of("User-Agent", "Mozilla/5.0"));
            id = playlistId(redirect.finalUrl(), TX_PLAYLIST_ID, TX_DISSTID);
            if (id.isBlank()) id = playlistId(redirect.text(), TX_PLAYLIST_ID, TX_DISSTID);
        }
        if (id.isBlank()) throw new IllegalArgumentException("无法识别 QQ 音乐歌单链接或 ID");
        String url = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1"
                + "&onlysong=0&new_format=1&disstid=" + enc(id)
                + "&loginUin=0&hostUin=0&format=json&inCharset=utf8&outCharset=utf-8"
                + "&notice=0&platform=yqq.json&needNewCode=0";
        JsonObject body = requestJson("GET", url, null, Map.of(
                "Referer", "https://y.qq.com/", "User-Agent", "Mozilla/5.0"));
        JsonArray lists = JsonUtil.arr(body, "cdlist");
        if (lists != null && !lists.isEmpty() && lists.get(0).isJsonObject()) {
            JsonObject cd = lists.get(0).getAsJsonObject();
            List<JsonObject> songs = new ArrayList<>();
            JsonArray raw = JsonUtil.arr(cd, "songlist");
            if (raw != null) for (JsonElement el : raw) {
                if (!el.isJsonObject() || songs.size() >= maxTracks) break;
                JsonObject song = txPlaylistSong(el.getAsJsonObject());
                if (song != null) songs.add(song);
            }
            return new PlaylistData(id, firstNonBlank(JsonUtil.str(cd, "dissname"), "QQ 音乐歌单 " + id),
                    decodeName(JsonUtil.str(cd, "desc")).replace("<br>", "\n").replace("<br/>", "\n"), songs);
        }
        JsonObject comm = new JsonObject();
        comm.addProperty("cv", 4747474);
        comm.addProperty("ct", 24);
        comm.addProperty("format", "json");
        comm.addProperty("inCharset", "utf-8");
        comm.addProperty("outCharset", "utf-8");
        comm.addProperty("platform", "yqq.json");
        comm.addProperty("needNewCode", 1);
        comm.addProperty("uin", 0);
        JsonObject param = new JsonObject();
        param.addProperty("disstid", Long.parseLong(id));
        param.addProperty("userinfo", 1);
        param.addProperty("tag", 1);
        param.addProperty("orderlist", 1);
        param.addProperty("song_begin", 0);
        param.addProperty("song_num", maxTracks);
        param.addProperty("onlysonglist", 0);
        param.addProperty("enc_host_uin", "");
        JsonObject req = new JsonObject();
        req.addProperty("module", "music.srfDissInfo.aiDissInfo");
        req.addProperty("method", "uniform_get_Dissinfo");
        req.add("param", param);
        JsonObject payload = new JsonObject();
        payload.add("comm", comm);
        payload.add("req_1", req);
        body = requestJson("POST", "https://u.y.qq.com/cgi-bin/musicu.fcg", payload.toString(), Map.of(
                "Origin", "https://y.qq.com", "Referer", "https://y.qq.com/", "Content-Type", "application/json"));
        JsonObject reqData = JsonUtil.obj(body, "req_1");
        JsonObject data = reqData == null ? null : JsonUtil.obj(reqData, "data");
        if (data == null) throw new IllegalStateException("QQ 音乐歌单读取失败");
        List<JsonObject> songs = new ArrayList<>();
        JsonArray raw = JsonUtil.arr(data, "songlist");
        if (raw != null) for (JsonElement el : raw) {
            if (!el.isJsonObject() || songs.size() >= maxTracks) break;
            JsonObject song = txPlaylistSong(el.getAsJsonObject());
            if (song != null) songs.add(song);
        }
        JsonObject info = JsonUtil.obj(data, "dirinfo");
        String title = info == null ? "" : JsonUtil.str(info, "title");
        String desc = info == null ? "" : decodeName(JsonUtil.str(info, "desc")).replace("<br>", "\n");
        return new PlaylistData(id, firstNonBlank(title, "QQ 音乐歌单 " + id), desc, songs);
    }

    private static JsonObject txPlaylistSong(JsonObject item) {
        JsonObject file = JsonUtil.obj(item, "file");
        String songmid = JsonUtil.str(item, "mid");
        String mediaMid = file == null ? "" : JsonUtil.str(file, "media_mid");
        if (songmid.isBlank() || mediaMid.isBlank()) return null;
        JsonObject album = JsonUtil.obj(item, "album");
        String albumName = album == null ? "" : JsonUtil.str(album, "name");
        String albumMid = album == null ? "" : JsonUtil.str(album, "mid");
        String pic = albumMid.isBlank() ? "" : "https://y.gtimg.cn/music/photo_new/T002R500x500M000" + albumMid + ".jpg";
        JsonObject o = base("tx", JsonUtil.str(item, "title"), formatTxSingers(JsonUtil.arr(item, "singer")),
                albumName, formatTime(JsonUtil.num(item, "interval")), pic.isBlank() ? null : pic);
        o.addProperty("songmid", songmid);
        o.addProperty("songId", JsonUtil.num(item, "id"));
        o.addProperty("strMediaMid", mediaMid);
        o.addProperty("albumId", albumMid);
        o.addProperty("albumMid", albumMid);
        List<Quality> qs = new ArrayList<>();
        if (JsonUtil.num(file, "size_128mp3") > 0) qs.add(new Quality("128k", null, formatSize(JsonUtil.num(file, "size_128mp3"))));
        if (JsonUtil.num(file, "size_320mp3") > 0) qs.add(new Quality("320k", null, formatSize(JsonUtil.num(file, "size_320mp3"))));
        if (JsonUtil.num(file, "size_flac") > 0) qs.add(new Quality("flac", null, formatSize(JsonUtil.num(file, "size_flac"))));
        if (JsonUtil.num(file, "size_hires") > 0) qs.add(new Quality("flac24bit", null, formatSize(JsonUtil.num(file, "size_hires"))));
        addQualities(o, qs.stream().map(Quality::type).toArray(String[]::new), qs);
        return o;
    }

    private static PlaylistData wyPlaylist(String input, int maxTracks) throws Exception {
        String token = "";
        String text = input;
        int tokenAt = text.indexOf("###");
        if (tokenAt >= 0) {
            token = text.substring(tokenAt + 3).trim();
            text = text.substring(0, tokenAt).trim();
        }
        String id = playlistId(text, WY_PLAYLIST_ID, Pattern.compile("[?&]id=(\\d+)"));
        if (id.isBlank() && text.startsWith("http")) {
            TextResponse redirect = requestText("GET", text, Map.of("User-Agent", "Mozilla/5.0"));
            id = playlistId(redirect.finalUrl(), WY_PLAYLIST_ID, Pattern.compile("[?&]id=(\\d+)"));
            if (id.isBlank()) id = playlistId(redirect.text(), WY_PLAYLIST_ID, Pattern.compile("[?&]id=(\\d+)"));
        }
        if (id.isBlank()) throw new IllegalArgumentException("无法识别网易云歌单链接或 ID");
        JsonObject body = requestJson("POST", "https://music.163.com/api/v6/playlist/detail",
                "id=" + enc(id) + "&n=" + maxTracks + "&s=8",
                Map.of("Referer", "https://music.163.com/", "Content-Type", "application/x-www-form-urlencoded",
                        "Cookie", token.isBlank() ? "" : "MUSIC_U=" + token));
        if (JsonUtil.num(body, "code") != 200) throw new IllegalStateException("网易云歌单读取失败");
        JsonObject playlist = JsonUtil.obj(body, "playlist");
        if (playlist == null) throw new IllegalStateException("网易云歌单不存在");

        Map<String, JsonObject> available = new LinkedHashMap<>();
        JsonArray tracks = JsonUtil.arr(playlist, "tracks");
        if (tracks != null) {
            for (JsonElement el : tracks) {
                if (!el.isJsonObject()) continue;
                String trackId = wySongId(el.getAsJsonObject());
                if (!trackId.isBlank()) available.putIfAbsent(trackId, el.getAsJsonObject());
            }
        }

        List<String> orderedIds = new ArrayList<>();
        JsonArray trackIds = JsonUtil.arr(playlist, "trackIds");
        if (trackIds != null) {
            for (JsonElement el : trackIds) {
                if (orderedIds.size() >= maxTracks) break;
                String trackId = "";
                if (el.isJsonObject()) trackId = wySongId(el.getAsJsonObject());
                else if (el.isJsonPrimitive()) trackId = el.getAsString().trim();
                if (!trackId.isBlank()) orderedIds.add(trackId);
            }
        }

        List<JsonObject> songs = new ArrayList<>();
        if (!orderedIds.isEmpty()) {
            List<String> missing = new ArrayList<>();
            for (String trackId : orderedIds) if (!available.containsKey(trackId)) missing.add(trackId);
            if (!missing.isEmpty()) available.putAll(fetchWySongDetails(missing));
            for (String trackId : orderedIds) {
                JsonObject item = available.get(trackId);
                if (item == null) continue;
                JsonObject converted = wyPlaylistSong(item);
                if (converted != null && songs.size() < maxTracks) songs.add(converted);
            }
        } else if (tracks != null) {
            for (JsonElement el : tracks) {
                if (!el.isJsonObject() || songs.size() >= maxTracks) break;
                JsonObject converted = wyPlaylistSong(el.getAsJsonObject());
                if (converted != null) songs.add(converted);
            }
        }

        JsonObject creator = JsonUtil.obj(playlist, "creator");
        String author = creator == null ? "" : JsonUtil.str(creator, "nickname");
        String description = firstNonBlank(JsonUtil.str(playlist, "description"),
                author.isBlank() ? "" : "作者：" + author);
        return new PlaylistData(id, firstNonBlank(JsonUtil.str(playlist, "name"), "网易云歌单 " + id), description, songs);
    }

    private static Map<String, JsonObject> fetchWySongDetails(List<String> ids) {
        Map<String, JsonObject> fetched = new LinkedHashMap<>();
        for (int start = 0; start < ids.size(); start += 200) {
            String chunk = String.join(",", ids.subList(start, Math.min(ids.size(), start + 200)));
            try {
                JsonObject detail = requestJson("GET",
                        "https://music.163.com/api/song/detail?ids=" + enc("[" + chunk + "]"), null,
                        Map.of("Referer", "https://music.163.com/"));
                JsonArray detailSongs = JsonUtil.arr(detail, "songs");
                if (detailSongs == null) continue;
                for (JsonElement el : detailSongs) {
                    if (!el.isJsonObject()) continue;
                    String trackId = wySongId(el.getAsJsonObject());
                    if (!trackId.isBlank()) fetched.putIfAbsent(trackId, el.getAsJsonObject());
                }
            } catch (Throwable t) {
                Log.d(TAG, "网易云歌单补充详情失败：" + t);
            }
        }
        return fetched;
    }

    private static String wySongId(JsonObject item) {
        long id = JsonUtil.num(item, "id");
        return id <= 0 ? "" : Long.toString(id);
    }

    private static JsonObject wyPlaylistSong(JsonObject item) {
        JsonObject album = JsonUtil.obj(item, "al");
        if (album == null) album = JsonUtil.obj(item, "album");
        String albumName = album == null ? "" : JsonUtil.str(album, "name");
        String pic = album == null ? "" : JsonUtil.str(album, "picUrl");
        String artists = formatWySingers(JsonUtil.arr(item, "ar"));
        if (artists.isBlank()) artists = formatWySingers(JsonUtil.arr(item, "artists"));
        long durationMs = JsonUtil.num(item, "dt");
        if (durationMs == 0) durationMs = JsonUtil.num(item, "duration");
        JsonObject o = base("wy", JsonUtil.str(item, "name"), artists, albumName,
                formatTime(durationMs / 1000L), pic.isBlank() ? null : pic);
        o.addProperty("songmid", JsonUtil.num(item, "id"));
        if (album != null) o.addProperty("albumId", JsonUtil.num(album, "id"));
        List<Quality> qs = new ArrayList<>();
        if (hasSize(item, "hr")) qs.add(new Quality("flac24bit", null, formatSize(sizeOf(item, "hr"))));
        if (hasSize(item, "sq")) qs.add(new Quality("flac", null, formatSize(sizeOf(item, "sq"))));
        if (hasSize(item, "h")) qs.add(new Quality("320k", null, formatSize(sizeOf(item, "h"))));
        if (hasSize(item, "l")) qs.add(new Quality("128k", null, formatSize(sizeOf(item, "l"))));
        addQualities(o, qs.stream().map(Quality::type).toArray(String[]::new), qs);
        return o;
    }
    private static PlaylistData mgPlaylist(String input, int maxTracks) throws Exception {
        String id = playlistId(input, MG_PLAYLIST_ID, Pattern.compile("[?&]playlistId=(\\d+)"));
        if (id.isBlank() && input.startsWith("http")) {
            TextResponse redirect = requestText("GET", input, Map.of(
                    "User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X)",
                    "Referer", "https://m.music.migu.cn/"));
            id = playlistId(redirect.finalUrl(), MG_PLAYLIST_ID, Pattern.compile("[?&]playlistId=(\\d+)"));
        }
        if (id.isBlank()) throw new IllegalArgumentException("无法识别咪咕歌单链接或 ID");
        List<JsonObject> songs = new ArrayList<>();
        int total = 0;
        for (int page = 1; page <= 100 && songs.size() < maxTracks; page++) {
            JsonObject body = requestJson("GET",
                    "https://app.c.nf.migu.cn/MIGUM3.0/resource/playlist/song/v2.0?pageNo=" + page
                            + "&pageSize=50&playlistId=" + enc(id), null,
                    Map.of("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X)",
                            "Referer", "https://m.music.migu.cn/"));
            if (!"000000".equals(JsonUtil.str(body, "code"))) throw new IllegalStateException("咪咕歌单读取失败");
            JsonObject data = JsonUtil.obj(body, "data");
            if (data == null) break;
            if (page == 1) total = (int) Math.max(0, JsonUtil.num(data, "totalCount"));
            JsonArray list = JsonUtil.arr(data, "songList");
            if (list == null || list.isEmpty()) break;
            for (JsonElement el : list) {
                if (!el.isJsonObject() || songs.size() >= maxTracks) break;
                addMgItem(songs, el.getAsJsonObject());
            }
            if (total > 0 && songs.size() >= total) break;
        }
        JsonObject info = requestJson("GET",
                "https://c.musicapp.migu.cn/MIGUM3.0/resource/playlist/v2.0?playlistId=" + enc(id), null,
                Map.of("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X)",
                        "Referer", "https://m.music.migu.cn/"));
        JsonObject data = JsonUtil.obj(info, "data");
        String name = data == null ? "" : JsonUtil.str(data, "title");
        String desc = data == null ? "" : JsonUtil.str(data, "summary");
        return new PlaylistData(id, firstNonBlank(name, "咪咕歌单 " + id), desc, songs);
    }

    private static PlaylistData kgPlaylist(String input, int maxTracks) throws Exception {
        String pageUrl = "";
        String collectionId = findGroup(input, KG_COLLECTION);
        String title = "";
        if (!collectionId.isBlank()) {
            pageUrl = input;
        } else {
            String id = findGroup(input, KG_SPECIAL_ID);
            if (id.isBlank() && input.matches("id_\\d+")) id = input.substring(3);
            if (id.isBlank() && input.matches("\\d+")) id = input;
            if (!id.isBlank()) pageUrl = "https://www.kugou.com/yy/special/single/" + id + ".html";
            else if (input.startsWith("http")) pageUrl = input;
            else throw new IllegalArgumentException("无法识别酷狗歌单链接或 ID");
        }
        if (!pageUrl.isBlank() && (pageUrl.startsWith("http") || collectionId.isBlank())) {
            TextResponse page = requestText("GET", pageUrl, Map.of(
                    "User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36",
                    "Referer", "https://www.kugou.com/"));
            if (collectionId.isBlank()) collectionId = findGroup(page.text(), KG_COLLECTION);
            if (collectionId.isBlank()) collectionId = findGroup(page.finalUrl(), KG_COLLECTION);
            Matcher titleMatcher = HTML_TITLE.matcher(page.text());
            if (titleMatcher.find()) title = decodeName(titleMatcher.group(1));
            title = title.replaceAll("_精选集_乐库频道_酷狗网.*$", "").trim();
        }
        if (collectionId.isBlank()) throw new IllegalStateException("酷狗分享页未返回歌单标识");
        List<JsonObject> songs = new ArrayList<>();
        int total = 0;
        for (int page = 1; page <= 50 && songs.size() < maxTracks; page++) {
            String params = "specialid=0&need_sort=1&module=CloudMusic&clientver=11409&pagesize=100"
                    + "&global_collection_id=" + collectionId + "&userid=0&page=" + page
                    + "&type=1&area_code=1&appid=1005";
            String signature = kgSignature(params, "android");
            JsonObject body = requestJson("GET",
                    "http://pubsongscdn.tx.kugou.com/v2/get_other_list_file?" + params + "&signature=" + signature,
                    null, Map.of("User-Agent", "Mozilla/5.0", "Referer", "https://www.kugou.com/"));
            JsonObject data = JsonUtil.obj(body, "data");
            if (data == null) throw new IllegalStateException("酷狗歌单读取失败");
            if (page == 1) total = (int) Math.max(0, JsonUtil.num(data, "count"));
            JsonArray list = JsonUtil.arr(data, "info");
            if (list == null || list.isEmpty()) break;
            for (JsonElement el : list) {
                if (!el.isJsonObject() || songs.size() >= maxTracks) break;
                addKgPlaylistSong(songs, el.getAsJsonObject());
            }
            if (total > 0 && songs.size() >= total) break;
        }
        return new PlaylistData(collectionId, firstNonBlank(title, "酷狗歌单 " + collectionId), "", songs);
    }

    static String kgPlaylistArtist(JsonObject item) {
        List<String> names = new ArrayList<>();
        JsonElement singers = item == null ? null : item.get("singerinfo");
        if (singers != null && singers.isJsonArray()) {
            for (JsonElement element : singers.getAsJsonArray()) {
                if (!element.isJsonObject()) continue;
                String name = JsonUtil.str(element.getAsJsonObject(), "name").trim();
                if (!name.isBlank() && !names.contains(name)) names.add(name);
            }
        } else if (singers != null && singers.isJsonObject()) {
            String name = JsonUtil.str(singers.getAsJsonObject(), "name").trim();
            if (!name.isBlank()) names.add(name);
        }
        if (names.isEmpty() && item != null) {
            String name = JsonUtil.str(item, "singername").trim();
            if (!name.isBlank()) names.add(name);
        }
        return String.join("、", names);
    }
    private static void addKgPlaylistSong(List<JsonObject> out, JsonObject item) {
        String hash = JsonUtil.str(item, "hash");
        String songmid = JsonUtil.str(item, "audio_id");
        if (songmid.isBlank()) songmid = JsonUtil.str(item, "audioid");
        if (hash.isBlank() || songmid.isBlank()) {
            Log.d(TAG, "跳过酷狗歌单曲目：hash 或 audio_id 为空");
            return;
        }
        JsonObject album = JsonUtil.obj(item, "albuminfo");
        String artist = kgPlaylistArtist(item);
        String rawName = JsonUtil.str(item, "name");
        String title = rawName;
        if (!artist.isBlank() && rawName.startsWith(artist + " - ")) title = rawName.substring(artist.length() + 3);
        else if (rawName.contains(" - ")) {
            if (artist.isBlank()) artist = rawName.substring(0, rawName.indexOf(" - "));
            title = rawName.substring(rawName.indexOf(" - ") + 3);
        }
        String albumName = album == null ? "" : JsonUtil.str(album, "name");
        String cover = kgCover(firstNonBlank(JsonUtil.str(item, "cover"), JsonUtil.str(item, "img")));
        JsonObject o = base("kg", decodeName(title), decodeName(artist), decodeName(albumName),
                formatTime(JsonUtil.num(item, "timelen") / 1000L), cover.isBlank() ? null : cover);
        o.addProperty("songmid", songmid);
        o.addProperty("hash", hash);
        o.addProperty("albumAudioId", JsonUtil.num(item, "mixsongid"));
        o.addProperty("albumId", album == null ? JsonUtil.str(item, "album_id") : JsonUtil.str(album, "id"));
        List<Quality> qs = new ArrayList<>();
        JsonArray goods = JsonUtil.arr(item, "relate_goods");
        if (goods != null) for (JsonElement el : goods) {
            if (!el.isJsonObject()) continue;
            JsonObject g = el.getAsJsonObject();
            String q = switch ((int) JsonUtil.num(g, "level")) {
                case 2 -> "128k";
                case 4 -> "320k";
                case 5 -> "flac";
                case 6 -> "flac24bit";
                default -> null;
            };
            if (q != null) qs.add(new Quality(q, JsonUtil.str(g, "hash"), formatSize(JsonUtil.num(g, "size"))));
        }
        addQualities(o, qs.stream().map(Quality::type).toArray(String[]::new), qs);
        out.add(o);
    }

    public static String detectPlaylistPlatform(String input) {
        String text = input == null ? "" : input.trim().toLowerCase(java.util.Locale.ROOT);
        if (text.isBlank()) return "";
        if (text.contains("kuwo.cn") || text.contains("酷我")) return "kw";
        if (text.contains("kugou.com") || text.contains("酷狗") || text.contains("collection_")
                || text.matches("id_\\d+")) return "kg";
        if (text.contains("y.qq.com") || text.contains("qq.com") || text.contains("qq 音乐") || text.contains("qq音乐")) return "tx";
        if (text.contains("music.163.com") || text.contains("163cn.tv") || text.contains("网易云")) return "wy";
        if (text.contains("migu.cn") || text.contains("咪咕")) return "mg";
        return "";
    }

    static String extractPlaylistInput(String input, String source) {
        String text = input == null ? "" : input.trim();
        String token = "";
        if ("wy".equals(source)) {
            int tokenAt = text.indexOf("###");
            if (tokenAt >= 0) {
                token = text.substring(tokenAt + 3).trim();
                text = text.substring(0, tokenAt).trim();
            }
        }
        Matcher url = SHARE_URL.matcher(text);
        if (url.find()) {
            String found = url.group().replaceAll("[,，。;；、)）\\]}】>]+$", "");
            if (!found.isBlank()) text = found;
        }
        return token.isBlank() ? text : text + "###" + token;
    }
    private static String playlistId(String input, Pattern first, Pattern second) {
        String text = input == null ? "" : input.trim();
        if (text.matches("\\d+")) return text;
        String id = findGroup(text, first);
        return id.isBlank() ? findGroup(text, second) : id;
    }

    private static String findGroup(String text, Pattern pattern) {
        if (text == null) return "";
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String kgSignature(String params, String platform) {
        String key = "web".equals(platform) ? "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt" : "OIlwieks28dk2k092lksi2UIkp";
        List<String> parts = new ArrayList<>(List.of(params.split("&")));
        Collections.sort(parts);
        try {
            return md5(key + String.join("", parts) + key);
        } catch (Exception e) {
            throw new IllegalStateException("酷狗请求签名失败", e);
        }
    }

    private static TextResponse requestText(String method, String url, Map<String, String> headers) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(20_000);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "text/html,application/json,text/plain,*/*");
        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
        for (var e : headers.entrySet()) {
            if (e.getValue() != null && !e.getValue().isBlank()) conn.setRequestProperty(e.getKey(), e.getValue());
        }
        int status = conn.getResponseCode();
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (stream != null) try (InputStream in = stream) {
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BYTES) throw new IllegalStateException("响应超过 8 MB");
            }
        }
        String text = out.toString(StandardCharsets.UTF_8);
        String finalUrl = conn.getURL().toString();
        conn.disconnect();
        if (status < 200 || status >= 300) throw new IllegalStateException("HTTP " + status + "：" + text.substring(0, Math.min(200, text.length())));
        return new TextResponse(text, finalUrl);
    }
    // ------------------------------------------------------------------ 公共构造

    private static JsonObject base(String source, String name, String singer, String album, String interval, String img) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name == null ? "" : name);
        o.addProperty("singer", singer == null ? "" : singer);
        o.addProperty("source", source);
        o.addProperty("songmid", "");
        o.addProperty("albumId", "");
        o.addProperty("interval", interval == null ? "00:00" : interval);
        o.addProperty("albumName", album == null ? "" : album);
        o.addProperty("img", img == null ? "" : img);
        o.addProperty("lrc", (String) null);
        o.addProperty("otherSource", (String) null);
        return o;
    }

    private static void addQualities(JsonObject o, String[] types, List<Quality> qualities) {
        JsonObject typeMap = new JsonObject();
        JsonArray array = new JsonArray();
        for (String type : types) {
            if (type == null || type.isBlank() || typeMap.has(type)) continue;
            Quality q = qualities == null ? null : qualities.stream().filter(x -> type.equals(x.type())).findFirst().orElse(null);
            String size = q == null ? null : q.size();
            JsonObject entry = new JsonObject();
            entry.addProperty("type", type);
            if (size == null) entry.add("size", com.google.gson.JsonNull.INSTANCE); else entry.addProperty("size", size);
            array.add(entry);
            JsonObject sizeObj = new JsonObject();
            if (size == null) sizeObj.add("size", com.google.gson.JsonNull.INSTANCE); else sizeObj.addProperty("size", size);
            if (q != null && q.hash() != null && !q.hash().isBlank()) sizeObj.addProperty("hash", q.hash());
            typeMap.add(type, sizeObj);
        }
        o.add("types", array);
        o.add("_types", typeMap);
    }

    static String kgArtistText(JsonObject item) {
        List<String> names = new ArrayList<>();
        JsonElement singersElement = item == null ? null : item.get("Singers");
        if (singersElement != null && singersElement.isJsonArray()) {
            for (JsonElement singer : singersElement.getAsJsonArray()) {
                String name = "";
                if (singer.isJsonObject()) {
                    JsonObject object = singer.getAsJsonObject();
                    for (String key : List.of("Name", "SingerName", "name", "singerName")) {
                        name = JsonUtil.str(object, key);
                        if (!name.isBlank()) break;
                    }
                } else if (singer.isJsonPrimitive()) {
                    name = singer.getAsString();
                }
                name = name == null ? "" : name.trim();
                if (!name.isBlank() && !names.contains(name)) names.add(name);
            }
        }
        if (names.isEmpty() && singersElement != null && singersElement.isJsonPrimitive()) {
            String name = singersElement.getAsString().trim();
            if (!name.isBlank()) names.add(name);
        }
        if (names.isEmpty() && item != null) {
            for (String key : List.of("SingerName", "Singer", "SingerNames")) {
                String name = JsonUtil.str(item, key).trim();
                if (!name.isBlank()) { names.add(name); break; }
            }
        }
        return String.join("、", names);
    }
    private static String formatSinger(String singer) {
        return singer == null ? "" : singer.replace("&", "、").replace(";", "、").trim();
    }

    private static String formatTxSingers(JsonArray singers) {
        List<String> names = new ArrayList<>();
        if (singers != null) for (JsonElement e : singers) if (e.isJsonObject()) {
            String n = JsonUtil.str(e.getAsJsonObject(), "name");
            if (!n.isBlank()) names.add(n);
        }
        return String.join("、", names);
    }

    private static String firstSingerMid(JsonObject song) {
        JsonArray singers = JsonUtil.arr(song, "singer");
        if (singers == null) return null;
        for (JsonElement e : singers) if (e.isJsonObject()) {
            String mid = JsonUtil.str(e.getAsJsonObject(), "mid");
            if (!mid.isBlank()) return mid;
        }
        return null;
    }

    private static String formatWySingers(JsonArray singers) {
        List<String> names = new ArrayList<>();
        if (singers != null) for (JsonElement e : singers) if (e.isJsonObject()) {
            String n = JsonUtil.str(e.getAsJsonObject(), "name");
            if (!n.isBlank()) names.add(n);
        }
        return String.join("、", names);
    }

    private static String formatMgSingers(JsonArray singers) {
        List<String> names = new ArrayList<>();
        if (singers != null) for (JsonElement e : singers) if (e.isJsonObject()) {
            String n = JsonUtil.str(e.getAsJsonObject(), "name");
            if (!n.isBlank()) names.add(n);
        }
        return String.join("、", names);
    }

    private static String kwCover(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty() || value.contains("{size}")) return "";
        return value.startsWith("http") ? value : "https://img1.kuwo.cn/star/albumcover/" + value;
    }

    private static String kgCover(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return "";
        value = value.replace("{size}", "500");
        return value.startsWith("http") ? value : "http://imge.kugou.com/stdmusic/500/" + value;
    }
    private static String decodeName(String text) {
        return text == null ? "" : text.replace("&apos;", "'").replace("&amp;", "&")
                .replace("&quot;", "\"").replace("&#39;", "'").trim();
    }

    private static String formatTime(long seconds) {
        if (seconds <= 0) return "00:00";
        long m = seconds / 60;
        long s = seconds % 60;
        return String.format("%02d:%02d", m, s);
    }

    private static String formatSize(long bytes) {
        if (bytes <= 0) return null;
        return String.format("%.2fM", bytes / 1024.0 / 1024.0);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v.trim();
        return "";
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String md5(String text) throws Exception {
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static JsonObject requestJson(String method, String url, String body, Map<String, String> headers) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(20_000);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "application/json,text/plain,*/*");
        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        for (var e : headers.entrySet()) conn.setRequestProperty(e.getKey(), e.getValue());
        if (body != null) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(bytes.length);
            if (conn.getRequestProperty("Content-Type") == null) {
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            }
            try (OutputStream out = conn.getOutputStream()) { out.write(bytes); }
        }
        int status = conn.getResponseCode();
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (stream != null) try (InputStream in = stream) {
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BYTES) throw new IllegalStateException("响应超过 8 MB");
            }
        }
        String text = out.toString(StandardCharsets.UTF_8);
        conn.disconnect();
        if (status < 200 || status >= 300) throw new IllegalStateException("HTTP " + status + "：" + text.substring(0, Math.min(200, text.length())));
        return JsonUtil.object(text);
    }

    private record Quality(String type, String hash, String size) {}

    private static final class HttpBridge {
        static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    }
}
