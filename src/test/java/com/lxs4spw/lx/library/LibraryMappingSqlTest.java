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
    void preservesPlaybackHistoryWhileRemovingTrackMapping() throws Exception {
        Class.forName("org.sqlite.JDBC");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            connection.createStatement().execute("PRAGMA foreign_keys=ON");
            connection.createStatement().execute("CREATE TABLE Track (id TEXT PRIMARY KEY)");
            connection.createStatement().execute("CREATE TABLE SyncScope (id TEXT PRIMARY KEY)");
            connection.createStatement().execute(
                    "CREATE TABLE SyncTrack (id TEXT PRIMARY KEY, scopeId TEXT NOT NULL,"
                            + " primaryTrackId TEXT, playbackTrackId TEXT,"
                            + " UNIQUE(scopeId,id),"
                            + " FOREIGN KEY(scopeId) REFERENCES SyncScope(id) ON DELETE RESTRICT,"
                            + " FOREIGN KEY(primaryTrackId) REFERENCES Track(id) ON DELETE SET NULL,"
                            + " FOREIGN KEY(playbackTrackId) REFERENCES Track(id) ON DELETE SET NULL)");
            connection.createStatement().execute(
                    "CREATE TABLE Playlist (id TEXT PRIMARY KEY, scopeId TEXT NOT NULL,"
                            + " UNIQUE(scopeId,id),"
                            + " FOREIGN KEY(scopeId) REFERENCES SyncScope(id) ON DELETE RESTRICT)");
            connection.createStatement().execute(
                    "CREATE TABLE PlaylistTrack (playlistId TEXT NOT NULL, syncTrackId TEXT NOT NULL,"
                            + " scopeId TEXT NOT NULL,"
                            + " PRIMARY KEY(playlistId,syncTrackId),"
                            + " FOREIGN KEY(scopeId,playlistId) REFERENCES Playlist(scopeId,id)"
                            + " ON DELETE CASCADE,"
                            + " FOREIGN KEY(scopeId,syncTrackId) REFERENCES SyncTrack(scopeId,id)"
                            + " ON DELETE RESTRICT)");
            connection.createStatement().execute(
                    "CREATE TABLE Listen (id TEXT PRIMARY KEY, syncTrackId TEXT, scopeId TEXT NOT NULL,"
                            + " FOREIGN KEY(scopeId) REFERENCES SyncScope(id) ON DELETE RESTRICT,"
                            + " FOREIGN KEY(scopeId,syncTrackId) REFERENCES SyncTrack(scopeId,id)"
                            + " ON DELETE RESTRICT)");
            connection.createStatement().execute("CREATE TEMP TABLE keep_tracks (id TEXT PRIMARY KEY)");
            connection.createStatement().execute("CREATE TEMP TABLE keep_playlists (id TEXT PRIMARY KEY)");

            execute(connection, "INSERT INTO SyncScope VALUES ('local')");
            execute(connection,
                    "INSERT INTO Track VALUES ('lx-keep'), ('lx-remove'), ('lx-unused')");
            execute(connection,
                    "INSERT INTO SyncTrack VALUES"
                            + " ('lx-keep','local','lx-keep','lx-keep'),"
                            + " ('lx-remove','local','lx-remove','lx-remove'),"
                            + " ('lx-unused','local','lx-unused','lx-unused')");
            execute(connection,
                    "INSERT INTO Playlist VALUES ('lx-pl-keep','local'), ('host-pl-1','local')");
            execute(connection,
                    "INSERT INTO PlaylistTrack VALUES"
                            + " ('lx-pl-keep','lx-keep','local'),"
                            + " ('lx-pl-keep','lx-remove','local'),"
                            + " ('host-pl-1','lx-remove','local')");
            execute(connection, "INSERT INTO Listen VALUES ('listen-1','lx-remove','local')");
            execute(connection, "INSERT INTO keep_tracks VALUES ('lx-keep')");
            execute(connection, "INSERT INTO keep_playlists VALUES ('lx-pl-keep')");

            Library.removeStaleMappingLinks(new JdbcSql(connection), "keep_tracks", "keep_playlists");
            Library.deleteUnreferencedSyncTracks(new JdbcSql(connection),
                    "id GLOB ? AND id NOT IN (SELECT id FROM keep_tracks)", "lx-*");

            assertEquals(1, count(connection, "SELECT COUNT(*) FROM PlaylistTrack"));
            assertEquals(1, count(connection,
                    "SELECT COUNT(*) FROM PlaylistTrack WHERE syncTrackId='lx-keep'"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM SyncTrack WHERE id='lx-unused'"));

            execute(connection, "DELETE FROM Track WHERE id IN ('lx-remove','lx-unused')");
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM Track WHERE id='lx-remove'"));
            assertEquals(1, count(connection, "SELECT COUNT(*) FROM SyncTrack WHERE id='lx-remove'"));
            assertEquals(1, count(connection, "SELECT COUNT(*) FROM Listen WHERE id='listen-1'"));
            assertEquals(1, count(connection,
                    "SELECT COUNT(*) FROM SyncTrack WHERE id='lx-remove'"
                            + " AND primaryTrackId IS NULL AND playbackTrackId IS NULL"));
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