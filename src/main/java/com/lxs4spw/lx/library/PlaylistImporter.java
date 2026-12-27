package com.lxs4spw.lx.library;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.lxs4spw.lx.catalog.CatalogSearch;
import com.lxs4spw.lx.core.JsonUtil;
import com.lxs4spw.lx.core.Log;
import org.sqlite.SQLiteConfig;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** 导入 LX Music 数据库、.lxmc 导出与文本歌单，并转换为统一曲目映射。 */
public final class PlaylistImporter {
    private static final String TAG = "playlist-import";

    private PlaylistImporter() {}

    public record ImportResult(List<TrackRecord> tracks, List<PlaylistRecord> playlists, int skipped, String source) {
        public ImportResult {
            tracks = tracks == null ? List.of() : List.copyOf(tracks);
            playlists = playlists == null ? List.of() : List.copyOf(playlists);
            source = source == null ? "" : source;
        }

        public String summary() {
            return "歌单 " + playlists.size() + " 个，曲目 " + tracks.size() + " 首"
                    + (skipped > 0 ? "，跳过 " + skipped + " 条" : "");
        }
    }

    public static ImportResult importLxDatabase(Path dbPath) throws Exception {
        if (dbPath == null || !Files.isRegularFile(dbPath)) {
            throw new IllegalStateException("找不到 LX Music 数据库：" + dbPath);
        }
        Class.forName("org.sqlite.JDBC");
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        config.setBusyTimeout(4000);
        Map<String, TrackRecord> tracks = new LinkedHashMap<>();
        List<PlaylistRecord> playlists = new ArrayList<>();
        int[] skipped = {0};
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + dbPath.toAbsolutePath(), config.toProperties())) {
            List<DbList> lists = new ArrayList<>();
            addBuiltInList(connection, lists, "love", "我的收藏");
            addBuiltInList(connection, lists, "default", "试听列表");
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT id,name FROM my_list ORDER BY position ASC")) {
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) lists.add(new DbList(rs.getString(1), rs.getString(2)));
                }
            }
            for (DbList list : lists) {
                List<TrackRecord> listTracks = readDatabaseList(connection, list.id(), tracks, skipped);
                if (listTracks.isEmpty()) continue;
                String id = "import-" + TrackRecord.shortHash("lxdb\u0000" + list.id());
                playlists.add(new PlaylistRecord(id, list.name(), "从 LX Music 导入", listTracks.stream().map(TrackRecord::id).toList()));
            }
        }
        Log.i(TAG, "LX 数据库导入完成：" + playlists.size() + " 个歌单，" + tracks.size() + " 首曲目");
        return new ImportResult(new ArrayList<>(tracks.values()), playlists, skipped[0], dbPath.toString());
    }

    private static void addBuiltInList(Connection connection, List<DbList> lists, String id, String name) throws Exception {
        try (PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*) FROM my_list_music_info WHERE listId=?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getLong(1) > 0) lists.add(new DbList(id, name));
            }
        }
    }

    private static List<TrackRecord> readDatabaseList(
            Connection connection, String listId, Map<String, TrackRecord> globalTracks, int[] skipped) throws Exception {
        String sql = "SELECT m.id,m.name,m.singer,m.source,m.interval,m.meta "
                + "FROM my_list_music_info m "
                + "LEFT JOIN my_list_music_info_order o ON m.id=o.musicInfoId AND o.listId=? "
                + "WHERE m.listId=? ORDER BY COALESCE(o.\"order\", 2147483647), m.rowid";
        List<TrackRecord> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, listId);
            ps.setString(2, listId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    try {
                        String metaText = rs.getString(6);
                        JsonObject meta = metaText == null || metaText.isBlank() ? new JsonObject() : JsonParser.parseString(metaText).getAsJsonObject();
                        JsonObject newInfo = new JsonObject();
                        newInfo.addProperty("id", rs.getString(1));
                        newInfo.addProperty("name", rs.getString(2));
                        newInfo.addProperty("singer", rs.getString(3));
                        newInfo.addProperty("source", rs.getString(4));
                        newInfo.addProperty("interval", rs.getString(5));
                        newInfo.add("meta", meta);
                        TrackRecord track = TrackRecord.fromNewMusicInfo(newInfo);
                        out.add(track);
                        globalTracks.putIfAbsent(track.id(), track);
                    } catch (Throwable t) {
                        skipped[0]++;
                        Log.d(TAG, "跳过无法映射的 LX 数据库曲目：" + t);
                    }
                }
            }
        }
        return out;
    }

    public static ImportResult importLxmc(Path file) throws Exception {
        if (file == null || !Files.isRegularFile(file)) throw new IllegalStateException("找不到歌单文件：" + file);
        byte[] raw = Files.readAllBytes(file);
        String text;
        if (raw.length >= 2 && (raw[0] & 0xff) == 0x1f && (raw[1] & 0xff) == 0x8b) {
            try (GZIPInputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(raw))) {
                text = new String(readAll(in), StandardCharsets.UTF_8);
            }
        } else {
            text = new String(raw, StandardCharsets.UTF_8);
        }
        JsonElement root = JsonParser.parseString(text);
        if (root.isJsonPrimitive() && root.getAsJsonPrimitive().isString()) {
            root = JsonParser.parseString(root.getAsString());
        }
        if (!root.isJsonObject()) throw new IllegalStateException("歌单文件顶层格式不受支持");
        JsonObject object = root.getAsJsonObject();
        String type = JsonUtil.str(object, "type");
        JsonObject data = JsonUtil.obj(object, "data");
        List<PlaylistRecord> playlists = new ArrayList<>();
        Map<String, TrackRecord> tracks = new LinkedHashMap<>();
        int skipped = 0;
        if (data != null && ("playListPart_v2".equals(type) || "playListPart".equals(type))) {
            skipped += addPlaylistData(data, "playListPart_v2".equals(type), tracks, playlists, file.getFileName().toString());
        } else if (data != null && data.has("userList")) {
            addFullListGroup(JsonUtil.arr(data, "loveList"), "我的收藏", tracks, playlists);
            addFullListGroup(JsonUtil.arr(data, "defaultList"), "试听列表", tracks, playlists);
            JsonArray userList = JsonUtil.arr(data, "userList");
            if (userList != null) for (JsonElement e : userList) {
                if (e.isJsonObject()) skipped += addPlaylistData(e.getAsJsonObject(), true, tracks, playlists, file.getFileName().toString());
            }
        } else if (object.has("list")) {
            skipped += addPlaylistData(object, looksNew(object), tracks, playlists, file.getFileName().toString());
        } else if (object.isJsonArray()) {
            throw new IllegalStateException("歌单文件数组格式需要包含名称与曲目");
        } else {
            throw new IllegalStateException("无法识别的 LX 歌单格式：" + type);
        }
        return new ImportResult(new ArrayList<>(tracks.values()), playlists, skipped, file.toString());
    }

    private static void addFullListGroup(JsonArray array, String name, Map<String, TrackRecord> tracks,
                                        List<PlaylistRecord> playlists) {
        if (array == null || array.isEmpty()) return;
        JsonObject holder = new JsonObject();
        holder.addProperty("name", name);
        holder.add("list", array);
        addPlaylistData(holder, true, tracks, playlists, name);
    }

    private static int addPlaylistData(JsonObject data, boolean newFormat, Map<String, TrackRecord> tracks,
                                       List<PlaylistRecord> playlists, String fallbackName) {
        String name = firstNonBlank(JsonUtil.str(data, "name"), fallbackName, "导入歌单");
        String sourceId = firstNonBlank(JsonUtil.str(data, "id"), name);
        JsonArray list = JsonUtil.arr(data, "list");
        if (list == null) return 0;
        List<String> ids = new ArrayList<>();
        int skipped = 0;
        for (JsonElement element : list) {
            if (!element.isJsonObject()) { skipped++; continue; }
            try {
                TrackRecord track = newFormat ? TrackRecord.fromNewMusicInfo(element.getAsJsonObject())
                        : TrackRecord.fromOldMusicInfo(element.getAsJsonObject());
                tracks.putIfAbsent(track.id(), track);
                if (!ids.contains(track.id())) ids.add(track.id());
            } catch (Throwable t) {
                skipped++;
                Log.d(TAG, "跳过无法映射的导出曲目：" + t);
            }
        }
        if (!ids.isEmpty()) {
            String id = "import-" + TrackRecord.shortHash("lxmc\u0000" + sourceId + "\u0000" + name);
            playlists.add(new PlaylistRecord(id, name, "从 LX Music 歌单文件导入", ids));
        }
        return skipped;
    }

    private static boolean looksNew(JsonObject data) {
        JsonArray list = JsonUtil.arr(data, "list");
        if (list == null || list.isEmpty() || !list.get(0).isJsonObject()) return true;
        return list.get(0).getAsJsonObject().has("meta");
    }

    /** 将在线平台分享歌单转换为统一曲目映射与宿主歌单。 */
    public static ImportResult importPlatformPlaylist(CatalogSearch.PlaylistResult playlist) {
        if (playlist == null || playlist.tracks().isEmpty()) {
            return new ImportResult(List.of(), List.of(), 0, "platform");
        }
        String sourceName = CatalogPlatforms.displayName(playlist.platform());
        String description = playlist.description().isBlank()
                ? sourceName + "平台歌单：" + playlist.sourceId()
                : sourceName + "平台歌单：" + playlist.description();
        String id = "platform-" + playlist.platform() + "-"
                + TrackRecord.shortHash(playlist.platform() + "\u0000" + playlist.sourceId() + "\u0000" + playlist.name());
        List<String> ids = playlist.tracks().stream().map(TrackRecord::id).toList();
        PlaylistRecord record = new PlaylistRecord(id, playlist.name(), description, ids);
        Log.i(TAG, "平台歌单转换完成：" + playlist.summary());
        return new ImportResult(playlist.tracks(), List.of(record), 0, "platform:" + playlist.platform());
    }
    public static ImportResult importTextContent(String name, String content, String platform) {
        String playlistName = firstNonBlank(name, "文本歌单");
        String selectedPlatform = CatalogPlatforms.isSupported(platform) ? platform : "wy";
        Map<String, TrackRecord> tracks = new LinkedHashMap<>();
        List<String> ids = new ArrayList<>();
        int skipped = 0;
        int processed = 0;
        for (String raw : content.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (++processed > 300) break;
            try {
                List<TrackRecord> found = searchLine(line, selectedPlatform);
                if (found.isEmpty()) { skipped++; continue; }
                TrackRecord track = found.get(0);
                tracks.putIfAbsent(track.id(), track);
                if (!ids.contains(track.id())) ids.add(track.id());
            } catch (Throwable t) {
                skipped++;
                Log.d(TAG, "文本歌单条目映射失败：" + line);
            }
        }
        List<PlaylistRecord> playlists = new ArrayList<>();
        if (!ids.isEmpty()) {
            playlists.add(new PlaylistRecord("import-" + TrackRecord.shortHash("text\u0000" + playlistName),
                    playlistName, "文本导入，搜索平台：" + CatalogPlatforms.displayName(selectedPlatform), ids));
        }
        return new ImportResult(new ArrayList<>(tracks.values()), playlists, skipped, "text");
    }

    private static List<TrackRecord> searchLine(String line, String platform) throws Exception {
        List<TrackRecord> found = CatalogSearch.search(platform, line, 1);
        if (!found.isEmpty()) return found;
        int sep = line.indexOf(" - ");
        if (sep > 0) {
            String swapped = line.substring(sep + 3).trim() + " " + line.substring(0, sep).trim();
            found = CatalogSearch.search(platform, swapped, 1);
            if (!found.isEmpty()) return found;
        }
        String normalized = line.replace('-', ' ').trim();
        if (normalized.equals(line)) return List.of();
        return CatalogSearch.search(platform, normalized, 1);
    }

    public static Library.WriteResult apply(ImportResult result) {
        if (result == null || result.playlists().isEmpty()) {
            return new Library.WriteResult(0, 0, 0, 0, 0, "没有可导入的歌单");
        }
        TrackStore.putAll(result.tracks());
        PlaylistStore.upsertAll(result.playlists());
        return MappingService.syncNow();
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) if (value != null && !value.isBlank()) return value.trim();
        return "";
    }

    private record DbList(String id, String name) {}
}
