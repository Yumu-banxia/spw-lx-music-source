package com.lxs4spw.lx.library;

import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.host.HostCompatibility;
import com.lxs4spw.lx.host.HostDb;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/** 宿主曲库同步器。只修改 lx- 与 lx-pl- 前缀的数据，并在首次写入前备份曲库。 */
public final class Library {
    private static final String TAG = "library";
    public static final String ID_PREFIX = "lx-";
    public static final String PLAYLIST_PREFIX = ID_PREFIX + "pl-";
    public static final String SEARCH_PLAYLIST_ID = PLAYLIST_PREFIX + "search";
    public static final long PINNED_MODIFIED_TIME = 1735689600000L;

    private static final String TRACK_UPSERT =
            "INSERT INTO Track (id,title,artist,album,albumArtist,genre,year,number,isFavorite,playCount,`order`,"
                    + "path,readable,size,addedTime,modifiedTime,coverRevision,duration,bitsPerSample,sampleRate,"
                    + "bitrate,audioHash,trackGain,trackPeak,albumGain,albumPeak) "
                    + "VALUES (?,?,?,?,?,?,?,?,0,0,?,?,1,?,?,?,?,?,0,0,0,'',0,1,0,1) "
                    + "ON CONFLICT(id) DO UPDATE SET title=excluded.title, artist=excluded.artist, album=excluded.album,"
                    + " albumArtist=excluded.albumArtist, genre=excluded.genre, year=excluded.year,"
                    + " number=excluded.number, `order`=excluded.`order`, path=excluded.path, readable=1,"
                    + " size=excluded.size, modifiedTime=excluded.modifiedTime, duration=excluded.duration,"
                    + " coverRevision=MAX(Track.coverRevision,excluded.coverRevision),"
                    + " bitsPerSample=excluded.bitsPerSample, sampleRate=excluded.sampleRate, bitrate=excluded.bitrate";

    private static final String ALBUM_UPSERT =
            "INSERT INTO Album (title,artist,cover,coverModifiedTime,coverRevision,year,about,isFavorite,trackCount) "
                    + "VALUES (?,?,?,?,1,?,'',0,?) "
                    + "ON CONFLICT(title,artist) DO UPDATE SET cover=CASE WHEN Album.cover='' OR Album.cover LIKE 'http://127.0.0.1:%/cover/%' THEN excluded.cover ELSE Album.cover END,"
                    + " coverModifiedTime=CASE WHEN (Album.cover='' OR Album.cover LIKE 'http://127.0.0.1:%/cover/%') AND Album.cover<>excluded.cover THEN excluded.coverModifiedTime ELSE Album.coverModifiedTime END,"
                    + " coverRevision=CASE WHEN (Album.cover='' OR Album.cover LIKE 'http://127.0.0.1:%/cover/%') AND Album.cover<>excluded.cover THEN Album.coverRevision+1 ELSE Album.coverRevision END,"
                    + " year=excluded.year, trackCount=excluded.trackCount";

    private static final String ARTIST_UPSERT =
            "INSERT INTO Artist (name,isAlbumArtist,cover,coverModifiedTime,coverRevision,about,website,isFavorite,isUserEdited) "
                    + "VALUES (?,?,?,?,1,'','',0,0) "
                    + "ON CONFLICT(name) DO UPDATE SET isAlbumArtist=CASE WHEN Artist.isAlbumArtist=1 THEN 1"
                    + " ELSE excluded.isAlbumArtist END,"
                    + " cover=CASE WHEN Artist.isUserEdited=0 AND (Artist.cover='' OR Artist.cover LIKE 'http://127.0.0.1:%/cover/%') AND Artist.cover<>excluded.cover THEN excluded.cover ELSE Artist.cover END,"
                    + " coverModifiedTime=CASE WHEN Artist.isUserEdited=0 AND (Artist.cover='' OR Artist.cover LIKE 'http://127.0.0.1:%/cover/%') AND Artist.cover<>excluded.cover THEN excluded.coverModifiedTime ELSE Artist.coverModifiedTime END,"
                    + " coverRevision=CASE WHEN Artist.isUserEdited=0 AND (Artist.cover='' OR Artist.cover LIKE 'http://127.0.0.1:%/cover/%') AND Artist.cover<>excluded.cover THEN Artist.coverRevision+1 ELSE Artist.coverRevision END";

    private static final String SYNC_SCOPE_INSERT =
            "INSERT INTO SyncScope (id,provider,status,containerIdentifier,environment,userRecordName,datasetId,"
                    + "recordZoneName,sessionId,engineStateData,lastSequenceNumber,initialSyncPhase,initialSyncCursor,"
                    + "blockingReason) VALUES ('local','None','LocalOnly','','NotConfigured','','','','',X'',0,"
                    + "'NotStarted','','None') ON CONFLICT(id) DO NOTHING";

    private static final String PLAYLIST_UPSERT =
            "INSERT INTO Playlist (id,title,coverModifiedTime,isUserEditedCover,description,createdTime,`order`,"
                    + "trackSort,trackSortDescending,scopeId,syncId,positionKey,mergeStateData) "
                    + "VALUES (?,?,0,0,?,?,?,0,0,'local',?,X'',X'') "
                    + "ON CONFLICT(id) DO UPDATE SET title=excluded.title, description=excluded.description";

    private static final String SYNC_TRACK_UPSERT =
            "INSERT INTO SyncTrack (id,scopeId,syncId,title,artist,album,albumArtist,genre,year,number,isFavorite,"
                    + "audioHash,duration,primaryTrackId,playbackTrackId,bindingEvidenceData,mergeStateData) "
                    + "SELECT id,'local',?,title,artist,album,albumArtist,genre,year,number,isFavorite,audioHash,"
                    + "duration,id,id,X'',X'' FROM Track WHERE id=? "
                    + "ON CONFLICT(id) DO UPDATE SET title=excluded.title, artist=excluded.artist,"
                    + " album=excluded.album, albumArtist=excluded.albumArtist, duration=excluded.duration";

    private static final String PLAYLIST_TRACK_INSERT =
            "INSERT INTO PlaylistTrack (playlistId,syncTrackId,addedTime,`order`,scopeId,syncId,isRemoved,"
                    + "positionKey,mergeStateData) VALUES (?,?,?,?,'local',?,0,X'',X'') "
                    + "ON CONFLICT(playlistId,syncTrackId) DO UPDATE SET `order`=excluded.`order`, isRemoved=0";

    private static final String REPAIR_ALBUM_COVER =
            "UPDATE Album SET cover=(SELECT ? || substr(t.id,4) FROM Track t"
                    + " WHERE t.album=Album.title AND t.albumArtist=Album.artist"
                    + " AND t.id GLOB ? LIMIT 1), coverModifiedTime=?, coverRevision=coverRevision+1"
                    + " WHERE (cover='' OR cover LIKE 'http://127.0.0.1:%/lx/%')"
                    + " AND EXISTS (SELECT 1 FROM Track t WHERE t.album=Album.title"
                    + " AND t.albumArtist=Album.artist AND t.id GLOB ?)";

    private static final String REPAIR_ARTIST_COVER =
            "UPDATE Artist SET cover=(SELECT ? || substr(t.id,4) FROM Track t"
                    + " JOIN TrackArtist ta ON ta.trackId=t.id WHERE ta.artist=Artist.name"
                    + " AND t.id GLOB ? LIMIT 1), coverModifiedTime=?, coverRevision=coverRevision+1"
                    + " WHERE isUserEdited=0 AND (cover='' OR cover LIKE 'http://127.0.0.1:%/lx/%')"
                    + " AND EXISTS (SELECT 1 FROM Track t JOIN TrackArtist ta ON ta.trackId=t.id"
                    + " WHERE ta.artist=Artist.name AND t.id GLOB ?)";
    private static final String DELETE_ORPHAN_ALBUM =
            "DELETE FROM Album WHERE title=? AND artist=? AND NOT EXISTS ("
                    + "SELECT 1 FROM Track t WHERE t.album=Album.title AND t.albumArtist=Album.artist)";

    private static final String DELETE_ORPHAN_ARTIST =
            "DELETE FROM Artist WHERE name=? AND isUserEdited=0 AND NOT EXISTS ("
                    + "SELECT 1 FROM TrackArtist ta WHERE ta.artist=Artist.name)";

    private static final String CLEAN_ORPHAN_ALBUMS =
            "DELETE FROM Album WHERE (cover LIKE 'http://127.0.0.1:%/cover/%'"
                    + " OR cover LIKE 'http://127.0.0.1:%/lx/%') AND NOT EXISTS ("
                    + "SELECT 1 FROM Track t WHERE t.album=Album.title AND t.albumArtist=Album.artist)";

    private static final String CLEAN_ORPHAN_ARTISTS =
            "DELETE FROM Artist WHERE isUserEdited=0 AND (cover LIKE 'http://127.0.0.1:%/cover/%'"
                    + " OR cover LIKE 'http://127.0.0.1:%/lx/%') AND NOT EXISTS ("
                    + "SELECT 1 FROM TrackArtist ta WHERE ta.artist=Artist.name)";

    private Library() {}

    public record WriteResult(int tracks, int albums, int artists, int playlists, int links, String error) {
        public boolean ok() { return error == null; }
        public String summary() {
            if (!ok()) return error;
            return "曲目 " + tracks + "、专辑 " + albums + "、艺术家 " + artists + "、歌单 " + playlists
                    + "（关联 " + links + "）";
        }
    }

    private record PreparedTrack(TrackRecord record, String path, long size) {}

    /** 将曲目映射与歌单映射完整同步到 SPW 原生曲库。 */
    public static WriteResult syncAll(
            Path dataDir,
            List<TrackRecord> tracks,
            List<PlaylistRecord> playlists,
            String baseUrl,
            String quality) {
        if (!HostDb.available()) return new WriteResult(0, 0, 0, 0, 0, "宿主曲库不可写：" + HostDb.dbPath());
        Map<String, PreparedTrack> prepared = new LinkedHashMap<>();
        for (TrackRecord track : tracks == null ? List.<TrackRecord>of() : tracks) {
            if (track == null || track.id().isBlank()) continue;
            boolean local = track.locallyStored() && Files.isRegularFile(Path.of(track.localPath()));
            if ("local".equals(track.platform()) && !local) continue;
            String path;
            long size = 0L;
            if (local) {
                path = track.normalizedLocalPath();
                try { size = Files.size(Path.of(path)); } catch (Throwable ignored) { }
            } else {
                if (baseUrl == null || baseUrl.isBlank()) continue;
                path = baseUrl + "/lx/" + track.id() + "?q=" + (quality == null || quality.isBlank() ? "auto" : quality);
            }
            prepared.put(track.id(), new PreparedTrack(track, path, size));
        }
        if (tracks != null && !tracks.isEmpty() && prepared.isEmpty()) {
            return new WriteResult(0, 0, 0, 0, 0, "没有可同步的曲目地址");
        }
        HostDb.backupOnce(dataDir, "mapping");
        try {
            WriteResult result = HostDb.onHost(sql -> syncOn(sql, prepared, playlists, baseUrl), true);
            if (result != null) HostDb.checkpoint("PASSIVE");
            return result == null ? new WriteResult(0, 0, 0, 0, 0, "宿主连接不可用，请重启宿主后重试") : result;
        } catch (Throwable t) {
            Log.w(TAG, "同步曲库映射失败：" + HostDb.brief(t), t);
            return new WriteResult(0, 0, 0, 0, 0, "同步失败：" + HostDb.brief(t));
        }
    }

    /** 在删除同步曲目前清理保留歌单中指向已移除曲目的关联。 */
    static void removeStaleMappingLinks(HostDb.Sql sql, String keepTracks, String keepPlaylists) throws Exception {
        sql.execUpdate("DELETE FROM PlaylistTrack WHERE playlistId GLOB ?"
                + " AND playlistId NOT IN (SELECT id FROM " + keepPlaylists + ")", PLAYLIST_PREFIX + "*");
        sql.execUpdate("DELETE FROM PlaylistTrack WHERE syncTrackId GLOB ?"
                + " AND syncTrackId NOT IN (SELECT id FROM " + keepTracks + ")", ID_PREFIX + "*");
    }

    /**
     * 删除已经没有歌单或播放记录引用的同步曲目。
     *
     * <p>{@code Listen} 对 {@code SyncTrack} 使用 ON DELETE RESTRICT。播放过曲目后直接删除
     * {@code SyncTrack} 会触发外键失败；保留该同步行可维持播放历史，删除 {@code Track} 时宿主的
     * ON DELETE SET NULL 会清空它持有的曲目引用。
     */
    static int deleteUnreferencedSyncTracks(HostDb.Sql sql, String selection, Object... args) throws Exception {
        return sql.execUpdate("DELETE FROM SyncTrack WHERE " + selection
                + " AND NOT EXISTS (SELECT 1 FROM PlaylistTrack pt"
                + " WHERE pt.scopeId=SyncTrack.scopeId AND pt.syncTrackId=SyncTrack.id)"
                + " AND NOT EXISTS (SELECT 1 FROM Listen l"
                + " WHERE l.scopeId=SyncTrack.scopeId AND l.syncTrackId=SyncTrack.id)", args);
    }

    private static WriteResult syncOn(
            HostDb.Sql sql, Map<String, PreparedTrack> tracks, List<PlaylistRecord> playlists, String baseUrl) throws Exception {
        long now = System.currentTimeMillis();
        sql.execUpdate(SYNC_SCOPE_INSERT);
        String suffix = Long.toUnsignedString(System.nanoTime());
        String keepTracks = "lx_keep_tracks_" + suffix;
        String keepPlaylists = "lx_keep_playlists_" + suffix;
        sql.exec("CREATE TEMP TABLE " + keepTracks + " (id TEXT PRIMARY KEY)");
        sql.exec("CREATE TEMP TABLE " + keepPlaylists + " (id TEXT PRIMARY KEY)");
        try {
            for (String id : tracks.keySet()) sql.execUpdate("INSERT OR IGNORE INTO " + keepTracks + " VALUES (?)", ID_PREFIX + id);
            List<PlaylistRecord> cleanPlaylists = new ArrayList<>();
            for (PlaylistRecord playlist : playlists == null ? List.<PlaylistRecord>of() : playlists) {
                if (playlist != null && !playlist.id().isBlank()) {
                    cleanPlaylists.add(playlist);
                    sql.execUpdate("INSERT OR IGNORE INTO " + keepPlaylists + " VALUES (?)", PLAYLIST_PREFIX + playlist.id());
                }
            }
            Map<String, String[]> removedAlbums = new LinkedHashMap<>();
            sql.query("SELECT DISTINCT album,albumArtist FROM Track WHERE id GLOB ?"
                            + " AND id NOT IN (SELECT id FROM " + keepTracks + ")",
                    new Object[] {ID_PREFIX + "*"}, stmt -> {
                        String album = stmt.getText(0);
                        String artist = stmt.getText(1);
                        if (album != null && artist != null) {
                            removedAlbums.put(album + "\u0000" + artist, new String[] {album, artist});
                        }
                    });
            Set<String> removedArtists = new LinkedHashSet<>();
            sql.query("SELECT DISTINCT artist FROM TrackArtist WHERE trackId GLOB ?"
                            + " AND trackId NOT IN (SELECT id FROM " + keepTracks + ")",
                    new Object[] {ID_PREFIX + "*"}, stmt -> {
                        String artist = stmt.getText(0);
                        if (artist != null && !artist.isBlank()) removedArtists.add(artist);
                    });

            removeStaleMappingLinks(sql, keepTracks, keepPlaylists);
            sql.execUpdate("DELETE FROM Playlist WHERE id GLOB ? AND id NOT IN (SELECT id FROM " + keepPlaylists + ")", PLAYLIST_PREFIX + "*");
            deleteUnreferencedSyncTracks(sql,
                    "id GLOB ? AND id NOT IN (SELECT id FROM " + keepTracks + ")", ID_PREFIX + "*");
            sql.execUpdate("DELETE FROM TrackArtist WHERE trackId GLOB ? AND trackId NOT IN (SELECT id FROM " + keepTracks + ")", ID_PREFIX + "*");
            sql.execUpdate("DELETE FROM Track WHERE id GLOB ? AND id NOT IN (SELECT id FROM " + keepTracks + ")", ID_PREFIX + "*");

            long trackOrder = sql.queryLong("SELECT COALESCE(MAX(`order`),0)+1 FROM Track");
            Map<String, Set<String>> albumArtists = new LinkedHashMap<>();
            Map<String, String> albumCovers = new LinkedHashMap<>();
            Set<String> artistNames = new LinkedHashSet<>();
            int trackCount = 0;
            for (PreparedTrack prepared : tracks.values()) {
                TrackRecord track = prepared.record();
                String artist = text(track.artist(), "未知艺术家");
                String album = text(track.album(), "未知专辑");
                String trackId = ID_PREFIX + track.id();
                String coverUrl = baseUrl == null || baseUrl.isBlank() ? "" : baseUrl + "/cover/" + track.id();
                int n = sql.execUpdate(
                        TRACK_UPSERT, trackId, text(track.title(), "未知曲目"), artist, album, artist, "", 0L, 0L,
                        trackOrder++, prepared.path(), prepared.size(), now, PINNED_MODIFIED_TIME,
                        prepared.path().startsWith("http://127.0.0.1:") ? 1 : 0, track.durationMs());
                if (n != 1) throw new IllegalStateException("曲目写入未生效：" + track.id());
                sql.execUpdate("DELETE FROM TrackArtist WHERE trackId=?", trackId);
                for (String name : artists(artist)) {
                    artistNames.add(name);
                    sql.execUpdate(ARTIST_UPSERT, name, 0L, coverUrl, now);
                    sql.execUpdate("INSERT OR IGNORE INTO TrackArtist (trackId,artist,isAlbumArtist,isPerformingArtist) VALUES (?,?,0,1)", trackId, name);
                }
                String albumKey = album + "\u0000" + artist;
                albumArtists.computeIfAbsent(albumKey, k -> new LinkedHashSet<>()).add(artist);
                albumCovers.putIfAbsent(albumKey, coverUrl);
                sql.execUpdate(ARTIST_UPSERT, artist, 1L, coverUrl, now);
                sql.execUpdate("INSERT OR IGNORE INTO TrackArtist (trackId,artist,isAlbumArtist,isPerformingArtist) VALUES (?,?,1,0)", trackId, artist);
                sql.execUpdate(SYNC_TRACK_UPSERT, stable("urn:com.lxs4spw:sync:entry:" + trackId), trackId);
                trackCount++;
            }
            for (String key : albumArtists.keySet()) {
                int sep = key.indexOf('\u0000');
                String album = key.substring(0, sep);
                String artist = key.substring(sep + 1);
                long count = sql.queryLong("SELECT COUNT(*) FROM Track WHERE album=? AND albumArtist=?", album, artist);
                sql.execUpdate(ALBUM_UPSERT, album, artist, albumCovers.getOrDefault(key, ""), now, 0L, count);
            }

            long playlistOrder = sql.queryLong("SELECT COALESCE(MAX(`order`),0)+1 FROM Playlist");
            int playlistCount = 0;
            int links = 0;
            for (PlaylistRecord playlist : cleanPlaylists) {
                String playlistId = PLAYLIST_PREFIX + playlist.id();
                boolean hostOwned = !sql.queryStrings(
                        "SELECT id FROM Playlist WHERE id=? AND (scopeId!='local' OR length(mergeStateData)>0)", playlistId).isEmpty();
                if (hostOwned) continue;
                boolean exists = !sql.queryStrings("SELECT id FROM Playlist WHERE id=?", playlistId).isEmpty();
                String syncId = stable("urn:com.lxs4spw:sync:playlist:" + playlistId);
                sql.execUpdate(PLAYLIST_UPSERT, playlistId, text(playlist.name(), "LX 音源歌单"),
                        text(playlist.description(), "由 LX Music 音源桥生成"), now, exists ? 0L : playlistOrder++, syncId);
                sql.execUpdate("DELETE FROM PlaylistTrack WHERE playlistId=?", playlistId);
                int position = 0;
                for (String trackIdRaw : playlist.trackIds()) {
                    PreparedTrack prepared = tracks.get(trackIdRaw);
                    if (prepared == null) continue;
                    String trackId = ID_PREFIX + prepared.record().id();
                    String memberId = stable("urn:com.lxs4spw:sync:member:" + playlistId + ":" + trackId);
                    int n = sql.execUpdate(PLAYLIST_TRACK_INSERT, playlistId, trackId, now, position, memberId);
                    if (n != 1) throw new IllegalStateException("歌单关联写入未生效：" + playlist.id() + " / " + trackIdRaw);
                    position++;
                    links++;
                }
                playlistCount++;
            }
            int removedAlbumRows = 0;
            for (String[] album : removedAlbums.values()) {
                removedAlbumRows += sql.execUpdate(DELETE_ORPHAN_ALBUM, album[0], album[1]);
            }
            int removedArtistRows = 0;
            for (String artist : removedArtists) {
                removedArtistRows += sql.execUpdate(DELETE_ORPHAN_ARTIST, artist);
            }
            if (removedAlbumRows > 0 || removedArtistRows > 0) {
                Log.i(TAG, "已清理孤立映射条目：专辑 " + removedAlbumRows + "，艺术家 " + removedArtistRows);
            }

            Log.i(TAG, "曲库映射同步完成：曲目 " + trackCount + "，歌单 " + playlistCount + "，关联 " + links);
            return new WriteResult(trackCount, albumArtists.size(), artistNames.size(), playlistCount, links, null);
        } finally {
            try { sql.exec("DROP TABLE IF EXISTS " + keepTracks); } catch (Throwable ignored) { }
            try { sql.exec("DROP TABLE IF EXISTS " + keepPlaylists); } catch (Throwable ignored) { }
        }
    }

    /** 端口或音质变化时更新远端行，下载得到的本地文件行保持不变。 */
    /** 端口或音质变化时更新远端行，下载得到的本地文件行保持不变。 */
    public static int rewritePaths(String baseUrl, String quality) {
        if (baseUrl == null || baseUrl.isBlank()) return 0;
        try {
            Integer n = HostDb.onHost(sql -> sql.execUpdate(
                    "UPDATE Track SET path=? || '/lx/' || substr(id,?) || '?q=' || ? WHERE id GLOB ?"
                            + " AND path LIKE 'http://127.0.0.1:%' AND path<>? || '/lx/' || substr(id,?) || '?q=' || ?",
                    baseUrl, ID_PREFIX.length() + 1, quality == null ? "auto" : quality, ID_PREFIX + "*",
                    baseUrl, ID_PREFIX.length() + 1, quality == null ? "auto" : quality), true);
            if (n != null && n > 0) HostDb.checkpoint("PASSIVE");
            return n == null ? 0 : n;
        } catch (Throwable t) {
            Log.w(TAG, "更新远端曲目地址失败：" + HostDb.brief(t));
            return 0;
        }
    }

    public static int repairReadable() {
        try {
            Integer n = HostDb.onHost(sql -> sql.execUpdate(
                    "UPDATE Track SET readable=1 WHERE id GLOB ? AND readable=0", ID_PREFIX + "*"), true);
            if (n != null && n > 0) HostDb.checkpoint("PASSIVE");
            return n == null ? 0 : n;
        } catch (Throwable t) { return 0; }
    }
    public static int countUnreadable() {
        try {
            Long n = HostDb.onHost(sql -> sql.queryLong(
                    "SELECT COUNT(*) FROM Track WHERE id GLOB ? AND readable=0", ID_PREFIX + "*"), false);
            return n == null ? 0 : n.intValue();
        } catch (Throwable t) { return 0; }
    }

    public static int countTracks() {
        return mappedTracks().orElse(0);
    }

    public static int countPlaylists() {
        return mappedPlaylists().orElse(0);
    }

    static OptionalInt mappedTracks() {
        return mappedCount("SELECT COUNT(*) FROM Track WHERE id GLOB ?", ID_PREFIX);
    }

    static OptionalInt mappedPlaylists() {
        return mappedCount("SELECT COUNT(*) FROM Playlist WHERE id GLOB ?", PLAYLIST_PREFIX);
    }

    private static OptionalInt mappedCount(String query, String prefix) {
        try {
            Long n = HostDb.onHost(sql -> sql.queryLong(query, prefix + "*"), false);
            return n == null ? OptionalInt.empty() : OptionalInt.of(n.intValue());
        } catch (Throwable t) { return OptionalInt.empty(); }
    }

    // 旧版本可能已经缓存了无封面的结果。只为 ID 与回环地址一致的旧 LX 行更新一次。
    private static final String REPAIR_TRACK_COVER =
            "UPDATE Track SET coverRevision=1 WHERE coverRevision=0 AND id GLOB 'lx-?*'"
                    + " AND path GLOB ('http://127.0.0.1:*/lx/' || substr(id,4) || '[?]*')";

    /** 修复旧版行封面缓存版本以及专辑、艺术家的封面地址。 */
    public static int repairCoverLinks(String baseUrl) {
        var diagnostics = HostCompatibility.covers();
        boolean available = HostDb.available();
        if (!available || baseUrl == null || baseUrl.isBlank()) {
            diagnostics.repairSkipped(available);
            return 0;
        }
        record Changes(int rows, int albums, int artists) {}
        String coverBase = baseUrl + "/cover/";
        long now = System.currentTimeMillis();
        try {
            Changes changed = HostDb.onHost(sql -> {
                int albums = sql.execUpdate(REPAIR_ALBUM_COVER,
                        coverBase, ID_PREFIX + "*", now, ID_PREFIX + "*");
                int artists = sql.execUpdate(REPAIR_ARTIST_COVER,
                        coverBase, ID_PREFIX + "*", now, ID_PREFIX + "*");
                int rows = sql.execUpdate(REPAIR_TRACK_COVER);
                return new Changes(rows, albums, artists);
            }, true);
            if (changed == null) {
                diagnostics.repairFailed(null);
                return 0;
            }
            diagnostics.repaired(changed.rows(), changed.albums(), changed.artists());
            int count = changed.rows() + changed.albums() + changed.artists();
            if (count > 0) {
                HostDb.checkpoint("PASSIVE");
                Log.i(TAG, "已修复 " + count + " 条曲库封面记录");
            }
            return count;
        } catch (Throwable t) {
            diagnostics.repairFailed(t);
            Log.w(TAG, "修复封面地址失败：" + t.getClass().getName());
            return 0;
        }
    }
    /** 删除没有曲目关联的插件专辑与艺术家条目，用户编辑过封面的艺术家会保留。 */
    public static int cleanupOrphanMetadata() {
        if (!HostDb.available()) return 0;
        try {
            Integer changed = HostDb.onHost(sql -> {
                int albums = sql.execUpdate(CLEAN_ORPHAN_ALBUMS);
                int artists = sql.execUpdate(CLEAN_ORPHAN_ARTISTS);
                return albums + artists;
            }, true);
            int count = changed == null ? 0 : changed;
            if (count > 0) {
                HostDb.checkpoint("PASSIVE");
                Log.i(TAG, "已清理 " + count + " 个孤立专辑或艺术家条目");
            }
            return count;
        } catch (Throwable t) {
            Log.w(TAG, "清理孤立专辑或艺术家失败：" + HostDb.brief(t));
            return 0;
        }
    }

    public static WriteResult purge() {
        if (!HostDb.available()) return new WriteResult(0, 0, 0, 0, 0, "宿主曲库不可写：" + HostDb.dbPath());
        try {
            WriteResult result = HostDb.onHost(sql -> {
                int links = sql.execUpdate("DELETE FROM PlaylistTrack WHERE playlistId GLOB ?", PLAYLIST_PREFIX + "*");
                sql.execUpdate("DELETE FROM PlaylistTrack WHERE syncTrackId GLOB ?", ID_PREFIX + "*");
                int playlists = sql.execUpdate("DELETE FROM Playlist WHERE id GLOB ?", PLAYLIST_PREFIX + "*");
                deleteUnreferencedSyncTracks(sql, "id GLOB ? AND scopeId='local'", ID_PREFIX + "*");
                sql.execUpdate("DELETE FROM TrackArtist WHERE trackId GLOB ?", ID_PREFIX + "*");
                int tracks = sql.execUpdate("DELETE FROM Track WHERE id GLOB ?", ID_PREFIX + "*");
                int albums = sql.execUpdate(CLEAN_ORPHAN_ALBUMS);
                int artists = sql.execUpdate(CLEAN_ORPHAN_ARTISTS);
                return new WriteResult(tracks, albums, artists, playlists, links, null);
            }, true);
            if (result != null) HostDb.checkpoint("PASSIVE");
            return result == null ? new WriteResult(0, 0, 0, 0, 0, "宿主连接不可用，请重启宿主后重试") : result;
        } catch (Throwable t) {
            return new WriteResult(0, 0, 0, 0, 0, "撤销失败：" + HostDb.brief(t));
        }
    }

    private static List<String> artists(String artist) {
        List<String> out = new ArrayList<>();
        if (artist == null) return out;
        for (String part : artist.split("[、/;]")) {
            String name = part.trim();
            if (!name.isEmpty() && !out.contains(name)) out.add(name);
        }
        return out;
    }

    private static String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    static String stable(String name) {
        try {
            UUID namespace = UUID.fromString("6ba7b811-9dad-11d1-80b4-00c04fd430c8");
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            digest.update(ByteBuffer.allocate(16).putLong(namespace.getMostSignificantBits())
                    .putLong(namespace.getLeastSignificantBits()).array());
            byte[] value = digest.digest(name.getBytes(StandardCharsets.UTF_8));
            value[6] = (byte) ((value[6] & 15) | 80);
            value[8] = (byte) ((value[8] & 63) | 128);
            ByteBuffer bytes = ByteBuffer.wrap(value);
            return new UUID(bytes.getLong(), bytes.getLong()).toString();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
}
