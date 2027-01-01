package com.lxs4spw.lx.library;

import com.lxs4spw.lx.core.ConfigStore;
import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.core.PluginPaths;
import com.lxs4spw.lx.host.HostCompatibility;
import com.lxs4spw.lx.host.HostDb;
import com.lxs4spw.lx.stream.StreamServer;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** 将 TrackStore 与 PlaylistStore 的变更合并后同步到宿主曲库。 */
public final class MappingService {
    private static final String TAG = "mapping-sync";
    private static final Object SYNC_LOCK = new Object();
    private static final Object SCHEDULE_LOCK = new Object();
    private static ScheduledExecutorService scheduler;
    private static ScheduledFuture<?> pending;
    private static volatile Library.WriteResult lastResult;
    private static volatile long lastSyncAt;

    private MappingService() {}

    /** 仅建立调度器；启动阶段不写宿主数据库，避免与 Steam Cloud 初始同步竞争。 */
    public static void start() {
        synchronized (SCHEDULE_LOCK) {
            if (scheduler == null || scheduler.isShutdown()) {
                scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "spw-lx-mapping");
                    t.setDaemon(true);
                    return t;
                });
            }
        }
    }

    public static void requestSync() {
        requestSync(600);
    }

    private static void requestSync(long delayMs) {
        synchronized (SCHEDULE_LOCK) {
            if (scheduler == null || scheduler.isShutdown()) return;
            if (pending != null && !pending.isDone()) pending.cancel(false);
            pending = scheduler.schedule(() -> {
                try { syncNow(); } catch (Throwable t) { Log.w(TAG, "后台同步失败：" + t); }
            }, Math.max(1, delayMs), TimeUnit.MILLISECONDS);
        }
    }

    /** 仅在宿主曲库行数与插件映射不一致时延迟补齐，正常启动保持零写入。 */
    public static void reconcileAfterStartup(long delayMs) {
        var diagnostics = HostCompatibility.covers();
        int expectedTracks = TrackStore.snapshot().size();
        int expectedPlaylists = PlaylistStore.snapshot().size();
        int cleanedMetadata = Library.cleanupOrphanMetadata();
        var tracks = Library.mappedTracks();
        var playlists = Library.mappedPlaylists();
        diagnostics.calibration(tracks, expectedTracks, playlists, expectedPlaylists);
        // 保留原有校准策略，报告中单独区分读取失败和实际零行。
        int mappedTracks = tracks.orElse(0);
        int mappedPlaylists = playlists.orElse(0);
        StreamServer server = StreamServer.get();
        String baseUrl = server == null ? null : server.baseUrl();
        int repairedCovers = Library.repairCoverLinks(baseUrl);
        if (expectedTracks == mappedTracks && expectedPlaylists == mappedPlaylists) {
            Log.i(TAG, "宿主映射已完整，跳过启动写入"
                    + (repairedCovers > 0 || cleanedMetadata > 0 ? "；封面修复 " + repairedCovers + "，孤立条目清理 " + cleanedMetadata : ""));
            return;
        }
        Log.i(TAG, "宿主映射需要校准：曲目 " + mappedTracks + "/" + expectedTracks
                + "，歌单 " + mappedPlaylists + "/" + expectedPlaylists);
        requestSync(delayMs);
    }

    public static void cancelPending() {
        synchronized (SCHEDULE_LOCK) {
            if (pending != null) pending.cancel(false);
            pending = null;
        }
    }

    public static Library.WriteResult clearAllMappings() {
        cancelPending();
        synchronized (SYNC_LOCK) {
            TrackStore.clear();
            PlaylistStore.clear();
            Library.WriteResult result = Library.purge();
            lastResult = result;
            lastSyncAt = System.currentTimeMillis();
            return result;
        }
    }

    public static Library.WriteResult syncNow() {
        synchronized (SYNC_LOCK) {
            StreamServer server = StreamServer.get();
            String baseUrl = server == null ? null : server.baseUrl();
            String quality = ConfigStore.getString("playback.json", "audio.quality", "auto").trim();
            Library.WriteResult result = Library.syncAll(
                    PluginPaths.dataDir(), TrackStore.snapshot(), PlaylistStore.snapshot(), baseUrl, quality);
            lastResult = result;
            lastSyncAt = System.currentTimeMillis();
            if (result.ok()) {
                Log.i(TAG, "映射已同步：" + result.summary());
                HostCompatibility.set("library-mapping", "曲库映射", HostCompatibility.CapabilityStatus.AVAILABLE, result.summary());
            } else {
                HostCompatibility.set("library-mapping", "曲库映射", HostCompatibility.CapabilityStatus.DEGRADED,
                        "最近同步失败，宿主曲库" + (HostDb.available() ? "可用" : "不可用"));
                Log.w(TAG, "映射同步失败：" + result.summary());
            }
            return result;
        }
    }

    public static Library.WriteResult lastResult() {
        return lastResult;
    }

    public static long lastSyncAt() {
        return lastSyncAt;
    }

    public static void close() {
        synchronized (SCHEDULE_LOCK) {
            if (pending != null) pending.cancel(false);
            pending = null;
            ScheduledExecutorService current = scheduler;
            scheduler = null;
            if (current != null) {
                current.shutdownNow();
                try {
                    current.awaitTermination(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        HostDb.checkpoint("TRUNCATE");
    }
}
