package com.lxs4spw.lx;

import com.lxs4spw.lx.library.Library;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LibraryCoverSqlTest {
    @Test
    void albumAndArtistCoverUpsertsWork() throws Exception {
        Class.forName("org.sqlite.JDBC");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            connection.createStatement().execute("CREATE TABLE Album (title TEXT,artist TEXT,cover TEXT,coverModifiedTime INTEGER,coverRevision INTEGER,year INTEGER,about TEXT,isFavorite INTEGER,trackCount INTEGER,PRIMARY KEY(title,artist))");
            connection.createStatement().execute("CREATE TABLE Artist (name TEXT PRIMARY KEY,isAlbumArtist INTEGER,cover TEXT,coverModifiedTime INTEGER,coverRevision INTEGER,about TEXT,website TEXT,isFavorite INTEGER,isUserEdited INTEGER)");
            connection.createStatement().execute("CREATE TABLE Track (id TEXT PRIMARY KEY,title TEXT,album TEXT,albumArtist TEXT)");
            connection.createStatement().execute("CREATE TABLE TrackArtist (trackId TEXT,artist TEXT)");
            String albumSql = constant("ALBUM_UPSERT");
            String artistSql = constant("ARTIST_UPSERT");
            String cover = "http://127.0.0.1:45331/cover/track-1";

            connection.createStatement().execute("INSERT INTO Album VALUES ('Album','Artist','local.jpg',1,1,0,'',0,1)");
            try (PreparedStatement ps = connection.prepareStatement(albumSql)) {
                ps.setString(1, "Album"); ps.setString(2, "Artist"); ps.setString(3, cover);
                ps.setLong(4, 100); ps.setLong(5, 0); ps.setLong(6, 2); ps.executeUpdate();
            }
            try (ResultSet rs = connection.createStatement().executeQuery("SELECT cover FROM Album")) {
                assertEquals("local.jpg", rs.getString(1), "existing local album cover should be preserved");
            }

            connection.createStatement().execute("INSERT INTO Artist VALUES ('Artist',1,'local.jpg',1,1,'','',0,1)");
            try (PreparedStatement ps = connection.prepareStatement(artistSql)) {
                ps.setString(1, "Artist"); ps.setLong(2, 1); ps.setString(3, cover); ps.setLong(4, 100); ps.executeUpdate();
            }
            try (ResultSet rs = connection.createStatement().executeQuery("SELECT cover FROM Artist")) {
                assertEquals("local.jpg", rs.getString(1), "user-edited artist cover should be preserved");
            }
        }
    }

    @Test
    void removesOrphanPluginMetadataOnly() throws Exception {
        Class.forName("org.sqlite.JDBC");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            connection.createStatement().execute("CREATE TABLE Album (title TEXT,artist TEXT,cover TEXT,coverModifiedTime INTEGER,coverRevision INTEGER,year INTEGER,about TEXT,isFavorite INTEGER,trackCount INTEGER,PRIMARY KEY(title,artist))");
            connection.createStatement().execute("CREATE TABLE Artist (name TEXT PRIMARY KEY,isAlbumArtist INTEGER,cover TEXT,coverModifiedTime INTEGER,coverRevision INTEGER,about TEXT,website TEXT,isFavorite INTEGER,isUserEdited INTEGER)");
            connection.createStatement().execute("CREATE TABLE Track (id TEXT PRIMARY KEY,title TEXT,album TEXT,albumArtist TEXT)");
            connection.createStatement().execute("CREATE TABLE TrackArtist (trackId TEXT,artist TEXT)");
            connection.createStatement().execute("INSERT INTO Album VALUES ('Plugin Album','Plugin Artist','http://127.0.0.1:45331/cover/abc',1,1,0,'',0,0)");
            connection.createStatement().execute("INSERT INTO Album VALUES ('Host Album','Host Artist','local.jpg',1,1,0,'',0,1)");
            connection.createStatement().execute("INSERT INTO Track VALUES ('host-1','Host Track','Host Album','Host Artist')");
            connection.createStatement().execute("INSERT INTO Artist VALUES ('Plugin Artist',1,'http://127.0.0.1:45331/cover/abc',1,1,'','',0,0)");
            connection.createStatement().execute("INSERT INTO Artist VALUES ('Host Artist',1,'local.jpg',1,1,'','',0,0)");
            connection.createStatement().execute("INSERT INTO Artist VALUES ('Edited Artist',0,'http://127.0.0.1:45331/cover/def',1,1,'','',0,1)");
            connection.createStatement().execute("INSERT INTO TrackArtist VALUES ('host-1','Host Artist')");

            assertEquals(1, connection.createStatement().executeUpdate(constant("CLEAN_ORPHAN_ALBUMS")));
            assertEquals(1, connection.createStatement().executeUpdate(constant("CLEAN_ORPHAN_ARTISTS")));
            try (ResultSet rs = connection.createStatement().executeQuery("SELECT title FROM Album")) {
                assertTrue(rs.next());
                assertEquals("Host Album", rs.getString(1));
                assertFalse(rs.next());
            }
            try (ResultSet rs = connection.createStatement().executeQuery("SELECT name FROM Artist ORDER BY name")) {
                assertTrue(rs.next());
                assertEquals("Edited Artist", rs.getString(1));
                assertTrue(rs.next());
                assertEquals("Host Artist", rs.getString(1));
                assertFalse(rs.next());
            }
        }
    }

    @Test
    void repairsLegacyAudioCoverPaths() throws Exception {
        Class.forName("org.sqlite.JDBC");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            connection.createStatement().execute("CREATE TABLE Album (title TEXT,artist TEXT,cover TEXT,coverModifiedTime INTEGER,coverRevision INTEGER,year INTEGER,about TEXT,isFavorite INTEGER,trackCount INTEGER,PRIMARY KEY(title,artist))");
            connection.createStatement().execute("CREATE TABLE Artist (name TEXT PRIMARY KEY,isAlbumArtist INTEGER,cover TEXT,coverModifiedTime INTEGER,coverRevision INTEGER,about TEXT,website TEXT,isFavorite INTEGER,isUserEdited INTEGER)");
            connection.createStatement().execute("CREATE TABLE Track (id TEXT PRIMARY KEY,title TEXT,album TEXT,albumArtist TEXT)");
            connection.createStatement().execute("CREATE TABLE TrackArtist (trackId TEXT,artist TEXT)");
            connection.createStatement().execute("INSERT INTO Album VALUES ('Album','Artist','http://127.0.0.1:45331/lx/abc?q=auto',1,1,0,'',0,1)");
            connection.createStatement().execute("INSERT INTO Artist VALUES ('Artist',1,'http://127.0.0.1:45331/lx/abc?q=auto',1,1,'','',0,0)");
            connection.createStatement().execute("INSERT INTO Track VALUES ('lx-abc','Track','Album','Artist')");
            connection.createStatement().execute("INSERT INTO TrackArtist VALUES ('lx-abc','Artist')");
            String base = "http://127.0.0.1:45331/cover/";
            try (PreparedStatement ps = connection.prepareStatement(constant("REPAIR_ALBUM_COVER"))) {
                ps.setString(1, base); ps.setString(2, "lx-*"); ps.setLong(3, 100); ps.setString(4, "lx-*");
                assertEquals(1, ps.executeUpdate());
            }
            try (PreparedStatement ps = connection.prepareStatement(constant("REPAIR_ARTIST_COVER"))) {
                ps.setString(1, base); ps.setString(2, "lx-*"); ps.setLong(3, 100); ps.setString(4, "lx-*");
                assertEquals(1, ps.executeUpdate());
            }
            try (ResultSet rs = connection.createStatement().executeQuery("SELECT cover,coverRevision FROM Album")) {
                assertEquals("http://127.0.0.1:45331/cover/abc", rs.getString(1));
                assertEquals(2, rs.getInt(2));
            }
            try (ResultSet rs = connection.createStatement().executeQuery("SELECT cover,coverRevision FROM Artist")) {
                assertEquals("http://127.0.0.1:45331/cover/abc", rs.getString(1));
                assertEquals(2, rs.getInt(2));
            }
        }
    }
    @Test
    void refreshesOnlyOldMatchingRemoteTrackCoversOnce() throws Exception {
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:"); var sql = db.createStatement()) {
            sql.execute("CREATE TABLE Track(id TEXT PRIMARY KEY,path TEXT,coverRevision INTEGER)");
            sql.execute("INSERT INTO Track VALUES ('lx-a','http://127.0.0.1:45331/lx/a?q=auto',0),"
                    + "('lx-b','http://127.0.0.1:45331/lx/b?q=auto',7),('lx-c','file:///music/local.flac',0),"
                    + "('lx-d','http://127.0.0.1:45331/lx/a?q=auto',0),('local','http://127.0.0.1:45331/lx/a?q=auto',0)");
            assertEquals(1, sql.executeUpdate(constant("REPAIR_TRACK_COVER")));
            assertEquals(0, sql.executeUpdate(constant("REPAIR_TRACK_COVER")));
            try (var rs = sql.executeQuery("SELECT group_concat(coverRevision) FROM (SELECT * FROM Track ORDER BY rowid)")) {
                assertEquals("1,7,0,0,0", rs.getString(1));
            }
        }
    }

    private static String constant(String name) throws Exception {
        Field field = Library.class.getDeclaredField(name);
        field.setAccessible(true);
        return (String) field.get(null);
    }
}
