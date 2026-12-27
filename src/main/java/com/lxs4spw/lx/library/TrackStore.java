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

/** 曲目注册表：流服务、下载管理、封面和宿主曲库共用同一稳定 ID。 */
public final class TrackStore {
    private static final String TAG = "store";
    private static final Object LOCK = new Object();
    private static final Map<String, TrackRecord> TRACKS = new LinkedHashMap<>();
    private static final Map<String, String> LOCAL_PATH_IDS = new LinkedHashMap<>();
    private static volatile Path file;

    private TrackStore() {}

    public static void init(Path dataDir) {
        synchronized (LOCK) {
            TRACKS.clear();
            LOCAL_PATH_IDS.clear();
            Path target = dataDir.resolve("tracks.json");
            file = target;
            if (!Files.isRegularFile(target)) return;
            try {
                String text = Files.readString(target, StandardCharsets.UTF_8);
                if (text.isBlank()) return;
                JsonObject root = JsonUtil.object(text);
                JsonArray array = JsonUtil.arr(root, "tracks");
                if (array == null) return;
                for (var element : array) {
                    if (!element.isJsonObject()) continue;
                    TrackRecord record = TrackRecord.fromJson(element.getAsJsonObject());
                    if (!record.id().isBlank()) TRACKS.put(record.id(), record);
                }
                rebuildLocalIndexLocked();
                Log.i(TAG, "已载入曲目映射：" + TRACKS.size() + " 首");
            } catch (Throwable t) {
                Log.w(TAG, "载入 tracks.json 失败：" + t);
            }
        }
    }

    public static TrackRecord get(String id) {
        synchronized (LOCK) { return TRACKS.get(id); }
    }

    public static List<TrackRecord> snapshot() {
        synchronized (LOCK) { return List.copyOf(TRACKS.values()); }
    }

    public static List<String> ids() {
        synchronized (LOCK) { return List.copyOf(TRACKS.keySet()); }
    }

    public static List<TrackRecord> putAll(Collection<TrackRecord> records) {
        synchronized (LOCK) {
            List<TrackRecord> saved = new ArrayList<>();
            for (TrackRecord record : records) {
                if (record == null || record.id().isBlank()) continue;
                TrackRecord existing = TRACKS.get(record.id());
                if (existing != null && record.localPath().isBlank() && existing.locallyStored()) {
                    record = record.withLocalPath(existing.localPath(), existing.downloadedQuality());
                }
                TRACKS.put(record.id(), record);
                LOCAL_PATH_IDS.remove(record.id());
                if (!record.localPath().isBlank()) LOCAL_PATH_IDS.put(record.normalizedLocalPath(), record.id());
                saved.add(record);
            }
            saveLocked();
            return List.copyOf(saved);
        }
    }

    public static void updateLocalPath(String id, Path localFile, String quality) {
        synchronized (LOCK) {
            TrackRecord current = TRACKS.get(id);
            if (current == null) return;
            String normalized = localFile.toAbsolutePath().normalize().toString();
            TrackRecord updated = current.withLocalPath(normalized, quality);
            TRACKS.put(id, updated);
            rebuildLocalIndexLocked();
            saveLocked();
        }
    }

    public static void clearLocalPath(String id) {
        synchronized (LOCK) {
            TrackRecord current = TRACKS.get(id);
            if (current == null) return;
            TRACKS.put(id, current.clearLocalPath());
            rebuildLocalIndexLocked();
            saveLocked();
        }
    }

    public static void updatePicUrl(String id, String picUrl) {
        synchronized (LOCK) {
            TrackRecord current = TRACKS.get(id);
            if (current == null || (picUrl != null && picUrl.equals(current.picUrl()))) return;
            TRACKS.put(id, current.withPicUrl(picUrl));
            saveLocked();
        }
    }
    public static void remove(String id) {
        synchronized (LOCK) {
            if (TRACKS.remove(id) != null) {
                PlaylistStore.removeTrackFromAll(id);
                rebuildLocalIndexLocked();
                saveLocked();
            }
        }
    }

    public static void retainOnly(Collection<String> ids) {
        synchronized (LOCK) {
            TRACKS.keySet().retainAll(ids);
            rebuildLocalIndexLocked();
            saveLocked();
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            TRACKS.clear();
            LOCAL_PATH_IDS.clear();
            saveLocked();
        }
    }

    /** 宿主封面读取传入本地文件时，返回可提供平台封面的曲目 ID。 */
    public static String coverIdForLocalPath(String path) {
        String id = idForLocalPath(path);
        if (id == null) return null;
        TrackRecord record = get(id);
        return record != null && !record.picUrl().isBlank() ? id : null;
    }

    public static String idForLocalPath(String path) {
        if (path == null || path.isBlank()) return null;
        String normalized;
        try {
            if (path.startsWith("file:")) normalized = Path.of(java.net.URI.create(path)).toAbsolutePath().normalize().toString();
            else normalized = Path.of(path).toAbsolutePath().normalize().toString();
        } catch (Throwable ignored) { normalized = path; }
        synchronized (LOCK) { return LOCAL_PATH_IDS.get(normalized); }
    }

    private static void rebuildLocalIndexLocked() {
        LOCAL_PATH_IDS.clear();
        for (TrackRecord record : TRACKS.values()) {
            if (!record.localPath().isBlank()) LOCAL_PATH_IDS.put(record.normalizedLocalPath(), record.id());
        }
    }

    private static void saveLocked() {
        Path target = file;
        if (target == null) return;
        try {
            JsonObject root = new JsonObject();
            root.addProperty("version", 2);
            JsonArray array = new JsonArray();
            for (TrackRecord record : TRACKS.values()) array.add(record.toJson());
            root.add("tracks", array);
            Files.createDirectories(target.getParent());
            Path temp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(temp, JsonUtil.pretty(root), StandardCharsets.UTF_8);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Throwable atomicFailed) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Throwable t) {
            Log.w(TAG, "保存 tracks.json 失败：" + t);
        }
    }
}
