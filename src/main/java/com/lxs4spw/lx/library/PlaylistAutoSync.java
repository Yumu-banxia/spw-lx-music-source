package com.lxs4spw.lx.library;

import com.lxs4spw.lx.core.ConfigStore;
import com.lxs4spw.lx.core.Log;

import java.nio.file.Files;
import java.nio.file.Path;

/** 检测 LX Music 数据库变化并按需导入。 */
public final class PlaylistAutoSync {
    private static final String TAG = "playlist-auto";
    private static final String CONFIG = "playlists.json";
    private static final String KEY = "lastDatabaseSync";

    private PlaylistAutoSync() {}

    public static PlaylistImporter.ImportResult syncIfChanged(Path database, boolean force) throws Exception {
        if (database == null || !Files.isRegularFile(database)) {
            if (force) throw new IllegalStateException("找不到 LX Music 数据库：" + database);
            return null;
        }
        long stamp = Files.getLastModifiedTime(database).toMillis();
        Path wal = database.resolveSibling(database.getFileName() + "-wal");
        if (Files.isRegularFile(wal)) stamp = Math.max(stamp, Files.getLastModifiedTime(wal).toMillis());
        long previous = ConfigStore.getLong(CONFIG, KEY, 0L);
        if (!force && stamp <= previous) return null;
        PlaylistImporter.ImportResult result = PlaylistImporter.importLxDatabase(database);
        if (!result.playlists().isEmpty()) {
            Library.WriteResult write = PlaylistImporter.apply(result);
            if (!write.ok()) throw new IllegalStateException(write.summary());
        }
        ConfigStore.setString(CONFIG, KEY, String.valueOf(stamp));
        Log.i(TAG, "LX 数据库歌单同步完成：" + result.summary());
        return result;
    }
}
