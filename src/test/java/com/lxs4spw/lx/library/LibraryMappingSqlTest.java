package com.lxs4spw.lx.library;

import com.lxs4spw.lx.host.HostDb;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class LibraryMappingSqlTest {
    @Test
    void removesReferencesBeforeDeletingRemovedTracks() throws Exception {
        Class.forName("org.sqlite.JDBC");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            connection.createStatement().execute("PRAGMA foreign_keys=ON");
            connection.createStatement().execute("CREATE TABLE Track (id TEXT PRIMARY KEY)");
            connection.createStatement().execute(
                    "CREATE TABLE SyncTrack (id TEXT PRIMARY KEY, primaryTrackId TEXT, playbackTrackId TEXT,"
                            + " FOREIGN KEY(primaryTrackId) REFERENCES Track(id),"
                            + " FOREIGN KEY(playbackTrackId) REFERENCES Track(id))");
            connection.createStatement().execute("CREATE TABLE Playlist (id TEXT PRIMARY KEY)");
            connection.createStatement().execute(
                    "CREATE TABLE PlaylistTrack (playlistId TEXT, syncTrackId TEXT,"
                            + " PRIMARY KEY(playlistId,syncTrackId),"
                            + " FOREIGN KEY(playlistId) REFERENCES Playlist(id),"
                            + " FOREIGN KEY(syncTrackId) REFERENCES SyncTrack(id))");
            connection.createStatement().execute("CREATE TEMP TABLE keep_tracks (id TEXT PRIMARY KEY)");
            connection.createStatement().execute("CREATE TEMP TABLE keep_playlists (id TEXT PRIMARY KEY)");

            execute(connection,
                    "INSERT INTO Track VALUES ('lx-keep'), ('lx-remove')");
            execute(connection,
                    "INSERT INTO SyncTrack VALUES ('lx-keep','lx-keep','lx-keep'),"
                            + " ('lx-remove','lx-remove','lx-remove')");
            execute(connection,
                    "INSERT INTO Playlist VALUES ('lx-pl-keep'), ('host-pl-1')");
            execute(connection,
                    "INSERT INTO PlaylistTrack VALUES"
                            + " ('lx-pl-keep','lx-keep'),"
                            + " ('lx-pl-keep','lx-remove'),"
                            + " ('host-pl-1','lx-remove')");
            execute(connection, "INSERT INTO keep_tracks VALUES ('lx-keep')");
            execute(connection, "INSERT INTO keep_playlists VALUES ('lx-pl-keep')");

            Library.removeStaleMappingLinks(new JdbcSql(connection), "keep_tracks", "keep_playlists");

            assertEquals(1, count(connection, "SELECT COUNT(*) FROM PlaylistTrack"));
            assertEquals(1, count(connection,
                    "SELECT COUNT(*) FROM PlaylistTrack WHERE syncTrackId='lx-keep'"));

            execute(connection, "DELETE FROM SyncTrack WHERE id='lx-remove'");
            execute(connection, "DELETE FROM Track WHERE id='lx-remove'");
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM SyncTrack WHERE id='lx-remove'"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM Track WHERE id='lx-remove'"));
            try (ResultSet violations = connection.createStatement().executeQuery("PRAGMA foreign_key_check")) {
                assertFalse(violations.next());
            }
        }
    }

    private static void execute(Connection connection, String sql) throws Exception {
        connection.createStatement().execute(sql);
    }

    private static int count(Connection connection, String sql) throws Exception {
        try (ResultSet result = connection.createStatement().executeQuery(sql)) {
            return result.next() ? result.getInt(1) : 0;
        }
    }

    private static final class JdbcSql implements HostDb.Sql {
        private final Connection connection;

        private JdbcSql(Connection connection) {
            this.connection = connection;
        }

        @Override
        public void exec(String sql, Object... args) throws Exception {
            execUpdate(sql, args);
        }

        @Override
        public int execUpdate(String sql, Object... args) throws Exception {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
                return statement.executeUpdate();
            }
        }

        @Override
        public void query(String sql, Object[] args, HostDb.RowReader reader) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long queryLong(String sql, Object... args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<String> queryStrings(String sql, Object... args) {
            throw new UnsupportedOperationException();
        }
    }
}