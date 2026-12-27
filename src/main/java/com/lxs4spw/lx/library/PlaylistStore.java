package com.lxs4spw.lx.library;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.JsonUtil;
import com.lxs4spw.lx.core.Log;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 曲目与歌单映射的持久化仓库。 */
public final class PlaylistStore {
    private static final String TAG = "playlist-store";
    private static final Object LOCK = new Object();
    private static final Map<String, PlaylistRecord> PLAYLISTS = new LinkedHashMap<>();
    private static volatile Path file;

    private PlaylistStore() {}

    public static void init(Path dataDir) {
        synchronized (LOCK) {
            PLAYLISTS.clear();
            Path target = dataDir.resolve("playlists.json");
            file = target;
            if (!Files.isRegularFile(target)) return;
            try {
                JsonObject root = JsonUtil.object(Files.readString(target, StandardCharsets.UTF_8));
                JsonArray array = JsonUtil.arr(root, "playlists");
                if (array != null) {
                    for (var element : array) {
                        if (!element.isJsonObject()) continue;
                        PlaylistRecord record = PlaylistRecord.fromJson(element.getAsJsonObject());
                        PLAYLISTS.put(record.id(), record);
                    }
                }
                Log.i(TAG, "已载入歌单映射：" + PLAYLISTS.size() + " 个");
            } catch (Throwable t) {
                Log.w(TAG, "载入 playlists.json 失败：" + t);
            }
        }
    }

    public static List<PlaylistRecord> snapshot() {
        synchronized (LOCK) {
            return List.copyOf(PLAYLISTS.values());
        }
    }

    public static PlaylistRecord get(String id) {
        synchronized (LOCK) {
            return PLAYLISTS.get(id);
        }
    }

    public static void upsert(PlaylistRecord record) {
        if (record == null) return;
        synchronized (LOCK) {
            PLAYLISTS.put(record.id(), record);
            saveLocked();
        }
    }

    public static void upsertAll(Collection<PlaylistRecord> records) {
        synchronized (LOCK) {
            for (PlaylistRecord record : records) {
                if (record != null) PLAYLISTS.put(record.id(), record);
            }
            saveLocked();
        }
    }

    public static void remove(String id) {
        synchronized (LOCK) {
            PLAYLISTS.remove(id);
            saveLocked();
        }
    }

    public static void removeTrackFromAll(String trackId) {
        synchronized (LOCK) {
            boolean changed = false;
            List<PlaylistRecord> updated = new ArrayList<>();
            for (PlaylistRecord record : PLAYLISTS.values()) {
                if (record.trackIds().contains(trackId)) {
                    List<String> ids = new ArrayList<>(record.trackIds());
                    ids.removeIf(trackId::equals);
                    updated.add(record.withTrackIds(ids));
                    changed = true;
                }
            }
            for (PlaylistRecord record : updated) PLAYLISTS.put(record.id(), record);
            if (changed) saveLocked();
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            PLAYLISTS.clear();
            saveLocked();
        }
    }

    private static void saveLocked() {
        Path target = file;
        if (target == null) return;
        try {
            JsonObject root = new JsonObject();
            root.addProperty("version", 1);
            JsonArray array = new JsonArray();
            for (PlaylistRecord record : PLAYLISTS.values()) array.add(record.toJson());
            root.add("playlists", array);
            Files.createDirectories(target.getParent());
            Path temp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(temp, JsonUtil.pretty(root), StandardCharsets.UTF_8);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Throwable atomicFailed) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Throwable t) {
            Log.w(TAG, "保存 playlists.json 失败：" + t);
        }
    }
}
