package com.lxs4spw.lx;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.JsonUtil;
import com.lxs4spw.lx.library.PlaylistImporter;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class PlaylistImporterTest {
    @Test
    void importsLxDatabaseListsAndOrder() throws Exception {
        Path dir = Files.createTempDirectory("lx-playlist-db");
        Path db = dir.resolve("lx.data.db");
        Class.forName("org.sqlite.JDBC");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            try (var st = c.createStatement()) {
                st.execute("CREATE TABLE my_list (id TEXT PRIMARY KEY, name TEXT NOT NULL, source TEXT, sourceListId TEXT, position INTEGER NOT NULL, locationUpdateTime INTEGER)");
                st.execute("CREATE TABLE my_list_music_info (id TEXT NOT NULL, listId TEXT NOT NULL, name TEXT NOT NULL, singer TEXT NOT NULL, source TEXT NOT NULL, interval TEXT, meta TEXT NOT NULL, UNIQUE(id,listId))");
                st.execute("CREATE TABLE my_list_music_info_order (listId TEXT NOT NULL, musicInfoId TEXT NOT NULL, `order` INTEGER NOT NULL)");
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO my_list VALUES (?,?,?,?,?,?)")) {
                ps.setString(1, "user-1"); ps.setString(2, "我的测试歌单"); ps.setString(3, ""); ps.setString(4, ""); ps.setInt(5, 0); ps.setLong(6, 1); ps.executeUpdate();
            }
            insertMusic(c, "wy_1", "default", "晴天", "周杰伦", "wy", "04:29", meta("wy", "1", "叶惠美", ""));
            insertMusic(c, "kg_2", "user-1", "夜曲", "周杰伦", "kg", "03:46", meta("kg", "abc", "十一月的萧邦", "HASH"));
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO my_list_music_info_order VALUES (?,?,?)")) {
                ps.setString(1, "user-1"); ps.setString(2, "kg_2"); ps.setInt(3, 0); ps.executeUpdate();
            }
        }
        PlaylistImporter.ImportResult result = PlaylistImporter.importLxDatabase(db);
        assertEquals(2, result.playlists().size(), "default and user playlist");
        assertEquals(2, result.tracks().size());
        assertTrue(result.playlists().stream().anyMatch(p -> p.name().equals("我的测试歌单") && p.trackIds().size() == 1));
        var kg = result.tracks().stream().filter(t -> t.platform().equals("kg")).findFirst().orElseThrow();
        assertEquals("HASH", JsonUtil.str(kg.oldMusicInfo(), "hash"));
    }

    @Test
    void importsCompressedLxmcNewFormat() throws Exception {
        Path dir = Files.createTempDirectory("lx-lxmc");
        Path file = dir.resolve("test.lxmc");
        JsonObject meta = meta("tx", "media123", "专辑", null);
        meta.addProperty("strMediaMid", "media123");
        meta.addProperty("albumMid", "albumMid");
        meta.addProperty("id", 42);
        JsonObject info = new JsonObject();
        info.addProperty("id", "tx_songmid"); info.addProperty("name", "测试歌曲"); info.addProperty("singer", "测试歌手");
        info.addProperty("source", "tx"); info.addProperty("interval", "03:20"); info.add("meta", meta);
        JsonArray list = new JsonArray(); list.add(info);
        JsonObject data = new JsonObject(); data.addProperty("id", "list-a"); data.addProperty("name", "导出歌单"); data.add("list", list);
        JsonObject root = new JsonObject(); root.addProperty("type", "playListPart_v2"); root.add("data", data);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bytes)) {
            gz.write(root.toString().getBytes(StandardCharsets.UTF_8));
        }
        Files.write(file, bytes.toByteArray());

        PlaylistImporter.ImportResult result = PlaylistImporter.importLxmc(file);
        assertEquals(1, result.playlists().size());
        assertEquals("导出歌单", result.playlists().get(0).name());
        assertEquals(1, result.tracks().size());
        assertEquals("media123", JsonUtil.str(result.tracks().get(0).oldMusicInfo(), "strMediaMid"));
    }

    private static JsonObject meta(String source, String songId, String album, String hash) {
        JsonObject meta = new JsonObject();
        meta.addProperty("songId", songId); meta.addProperty("albumName", album); meta.addProperty("picUrl", "");
        meta.addProperty("albumId", "9");
        JsonArray qualities = new JsonArray();
        JsonObject q = new JsonObject(); q.addProperty("type", "320k"); q.addProperty("size", "4M"); qualities.add(q);
        meta.add("qualitys", qualities);
        JsonObject map = new JsonObject(); JsonObject one = new JsonObject(); one.addProperty("size", "4M"); map.add("320k", one); meta.add("_qualitys", map);
        if (hash != null) { meta.addProperty("hash", hash); meta.addProperty("albumAudioId", "mix"); }
        return meta;
    }

    private static void insertMusic(Connection c, String id, String listId, String name, String singer,
                                    String source, String interval, JsonObject meta) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO my_list_music_info VALUES (?,?,?,?,?,?,?)")) {
            ps.setString(1, id); ps.setString(2, listId); ps.setString(3, name); ps.setString(4, singer);
            ps.setString(5, source); ps.setString(6, interval); ps.setString(7, meta.toString()); ps.executeUpdate();
        }
    }
}
