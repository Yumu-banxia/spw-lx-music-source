package com.lxs4spw.lx;

import com.lxs4spw.lx.catalog.CatalogSearch;
import com.lxs4spw.lx.core.ConfigStore;
import com.lxs4spw.lx.core.DataPaths;
import com.lxs4spw.lx.core.HostWorker;
import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.core.PluginPaths;
import com.lxs4spw.lx.download.DownloadManager;
import com.lxs4spw.lx.host.HostCoverHook;
import com.lxs4spw.lx.host.HostCompatibility;
import com.lxs4spw.lx.host.HostDb;
import com.lxs4spw.lx.host.HostPlayback;
import com.lxs4spw.lx.host.HostPlaybackCoverHook;
import com.lxs4spw.lx.host.HostRefreshHook;
import com.lxs4spw.lx.library.CatalogPlatforms;
import com.lxs4spw.lx.library.CoverService;
import com.lxs4spw.lx.library.Library;
import com.lxs4spw.lx.library.MappingService;
import com.lxs4spw.lx.library.PlaylistImporter;
import com.lxs4spw.lx.library.PlaylistAutoSync;
import com.lxs4spw.lx.library.PlaylistRecord;
import com.lxs4spw.lx.library.PlaylistStore;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.library.TrackStore;
import com.lxs4spw.lx.source.LxSourceEngine;
import com.lxs4spw.lx.source.SourceManager;
import com.lxs4spw.lx.stream.StreamServer;
import com.lxs4spw.lx.ui.host.LxHostUi;
import com.xuncorp.spw.workshop.api.PluginContext;
import com.xuncorp.spw.workshop.api.PluginPermission;
import com.xuncorp.spw.workshop.api.SpwPlugin;
import com.xuncorp.spw.workshop.api.WorkshopApi;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** 插件入口与配置页按钮回调。 */
public final class LxPlugin extends SpwPlugin {
    private static final String TAG = "plugin";
    public static final String ID = "com.lxs4spw.lx.source";

    private static volatile boolean started;
    private static volatile ScheduledExecutorService timers;
    private static volatile ExecutorService worker;

    public LxPlugin(PluginContext pluginContext) {
        super(pluginContext);
    }

    @Override
    public synchronized void start() {
        if (started) return;
        try {
            Path dataDir = PluginPaths.dataDir();
            Log.init(dataDir);
            PluginContext context = getPluginContext();
            HostCompatibility.start(context.getSpwVersion(), context.getPluginVersion());
            Log.i(TAG, "启动：SPW " + context.getSpwVersion() + "，插件 " + context.getPluginVersion());

            HostWorker.get().start();
            TrackStore.init(dataDir);
            PlaylistStore.init(dataDir);
            int port = StreamServer.start();
            String baseUrl = StreamServer.get() == null ? null : StreamServer.get().baseUrl();
            Log.i(TAG, "回环服务：" + (baseUrl == null ? "未启动" : baseUrl) + "（端口 " + port + "）");
            HostCompatibility.set("stream-loopback", "回环音频服务", port > 0 ? HostCompatibility.CapabilityStatus.AVAILABLE : HostCompatibility.CapabilityStatus.UNAVAILABLE, baseUrl == null ? "监听失败" : baseUrl);
            HostCompatibility.set("library-db", "宿主曲库桥",
                    HostDb.available() ? HostCompatibility.CapabilityStatus.AVAILABLE : HostCompatibility.CapabilityStatus.UNAVAILABLE,
                    HostDb.dbPath().getFileName().toString());

            worker = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "spw-lx-worker");
                t.setDaemon(true);
                return t;
            });
            timers = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "spw-lx-timer");
                t.setDaemon(true);
                return t;
            });

            Log.i(TAG, HostCoverHook.install(CoverService::coverForTrack));
            Log.i(TAG, HostPlaybackCoverHook.install(CoverService::coverForTrack));
            Log.i(TAG, HostPlayback.install());
            Log.i(TAG, HostRefreshHook.install(LxPlugin::repairReadableInternal));
            LxHostUi.start();
            HostWorker.get().submit(HostPlayback::arm);

            timers.scheduleAtFixedRate(() -> HostWorker.get().submit(() -> {
                try {
                    if (!HostPlayback.hooked()) HostPlayback.arm();
                    if (Library.countUnreadable() > 0) repairReadableInternal();
                } catch (Throwable t) {
                    Log.d(TAG, "保活异常：" + t);
                }
            }), 4, 10, TimeUnit.SECONDS);

            DownloadManager.setPersistenceDirectory(dataDir);
            DownloadManager.start();
            MappingService.start();
            timers.schedule(() -> {
                ExecutorService startupExecutor = worker;
                if (startupExecutor == null || startupExecutor.isShutdown()) return;
                startupExecutor.submit(() -> {
                    try {
                        if (ConfigStore.getBoolean("playlists.json", "autoSync", true)) {
                            PlaylistAutoSync.syncIfChanged(DataPaths.defaultLxDatabase(), false);
                        }
                    } catch (Throwable t) {
                        Log.d(TAG, "启动歌单增量导入失败：" + t);
                    }
                    try {
                        MappingService.reconcileAfterStartup(0);
                    } catch (Throwable t) {
                        HostCompatibility.covers().calibrationFailed(t);
                        Log.d(TAG, "启动映射校准失败：" + t);
                    }
                });
            }, 15, TimeUnit.SECONDS);
            worker.submit(() -> {
                try {
                    SourceManager.ensureLoaded();
                } catch (Throwable ignored) {
                    // 错误已记录，配置页可手动重载查看。
                }
            });

            try {
                WorkshopApi.manager().createConfigManager().addConfigChangeListener("playback.json", helper -> {
                    helper.reload();
                    applyQualityToPaths();
                });
            } catch (Throwable t) {
                Log.d(TAG, "注册配置监听失败：" + t);
            }
            started = true;
            Log.i(TAG, "启动完成");
        } catch (Throwable t) {
            Log.e(TAG, "启动失败，宿主继续运行", t);
        }
    }

    @Override
    public synchronized void stop() {
        if (!started) return;
        started = false;
        ScheduledExecutorService timer = timers;
        timers = null;
        if (timer != null) timer.shutdownNow();
        LxHostUi.stop();
        DownloadManager.shutdown();
        MappingService.close();
        ExecutorService exec = worker;
        worker = null;
        if (exec != null) exec.shutdownNow();
        try { SourceManager.close(); } catch (Throwable ignored) { }
        HostCoverHook.uninstall();
        HostPlaybackCoverHook.uninstall();
        HostRefreshHook.uninstall();
        HostPlayback.uninstall();
        StreamServer.stop();
        HostWorker.get().stop();
        Log.i(TAG, "已停止");
    }

    @Override
    public void update() {
        Log.i(TAG, "准备热更新：停止旧版资源");
        stop();
        ClassLoader loader = getClass().getClassLoader();
        if (loader instanceof AutoCloseable closeable) {
            try {
                closeable.close();
                Log.i(TAG, "旧版插件类加载器已关闭");
            } catch (Throwable t) {
                Log.w(TAG, "关闭旧版插件类加载器失败：" + t);
            }
        }
    }

    @Override
    public void delete() {
        stop();
    }

    // ---------------------------------------------------------------- 配置页按钮

    public static void syncMappingNow() {
        runAsync("同步曲库映射", () -> {
            Library.WriteResult result = MappingService.syncNow();
            if (!result.ok()) throw new IllegalStateException(result.summary());
            toast("映射已同步：" + result.summary(), WorkshopApi.Ui.ToastType.Success);
        });
    }

    public static void importLxPlaylists() {
        String configured = ConfigStore.getString("playlists.json", "lxDatabase", "").trim();
        Path db = configured.isEmpty() ? DataPaths.defaultLxDatabase() : Path.of(configured);
        runAsync("导入 LX Music 歌单", () -> {
            PlaylistImporter.ImportResult imported = PlaylistAutoSync.syncIfChanged(db, true);
            toast("🎵 " + (imported == null ? "没有可导入歌单" : imported.summary()), WorkshopApi.Ui.ToastType.Success);
        });
    }
    public static void openControlCenter() {
        LxHostUi.open();
    }
    public static void importNetworkSource() {
        String url = ConfigStore.getString("source.json", "script.url", "").trim();
        if (!(url.startsWith("http://") || url.startsWith("https://"))) {
            toast("请先填写以 http:// 或 https:// 开头的网络音源地址", WorkshopApi.Ui.ToastType.Warning);
            return;
        }
        runAsync("从网络导入音源", () -> {
            LxSourceEngine engine = SourceManager.reload();
            StreamServer server = StreamServer.get();
            if (server != null) server.clearResolvedCache();
            toast("网络音源已载入：" + engine.scriptName() + "；平台 "
                    + String.join("、", engine.declaredSources().keySet()), WorkshopApi.Ui.ToastType.Success);
        });
    }
    public static void reloadSource() {
        runAsync("重新载入 LX 音源", () -> {
            LxSourceEngine engine = SourceManager.reload();
            StreamServer server = StreamServer.get();
            if (server != null) server.clearResolvedCache();
            toast("音源已载入：" + engine.scriptName() + "；平台 "
                    + String.join("、", engine.declaredSources().keySet()), WorkshopApi.Ui.ToastType.Success);
        });
    }

    public static void searchAndImport() {
        String query = ConfigStore.getString("search.json", "search.query", "").trim();
        String platform = ConfigStore.getString("search.json", "search.platform", "kw").trim().toLowerCase();
        int limit = Math.max(1, Math.min(50, ConfigStore.getInt("search.json", "search.limit", 20)));
        if (query.isEmpty()) {
            toast("请先填写搜索词", WorkshopApi.Ui.ToastType.Warning);
            return;
        }
        if (!CatalogPlatforms.isSupported(platform)) {
            toast("不支持的平台：" + platform, WorkshopApi.Ui.ToastType.Error);
            return;
        }
        runAsync("搜索并导入", () -> {
            LxSourceEngine engine = SourceManager.ensureLoaded();
            if (!engine.supportsPlatform(platform)) {
                throw new IllegalStateException("当前 LX 音源没有声明支持 " + CatalogPlatforms.displayName(platform));
            }
            List<TrackRecord> tracks = CatalogSearch.search(platform, query, limit);
            if (tracks.isEmpty()) throw new IllegalStateException("没有找到可导入的曲目");
            List<TrackRecord> saved = TrackStore.putAll(tracks);
            List<String> ids = saved.stream().map(TrackRecord::id).toList();
            PlaylistStore.upsert(PlaylistRecord.search(query, ids));
            Library.WriteResult result = MappingService.syncNow();
            if (!result.ok()) throw new IllegalStateException(result.summary());
            toast("已映射 " + ids.size() + " 首：" + query + "（" + CatalogPlatforms.displayName(platform) + "）",
                    WorkshopApi.Ui.ToastType.Success);
        });
    }

    public static void clearImported() {
        runAsync("清理导入", () -> {
            Library.WriteResult result = MappingService.clearAllMappings();
            if (!result.ok()) throw new IllegalStateException(result.summary());
            Path covers = PluginPaths.dataDir().resolve("covers");
            if (Files.isDirectory(covers)) try (var stream = Files.list(covers)) {
                stream.forEach(path -> { try { Files.deleteIfExists(path); } catch (Throwable ignored) { } });
            }
            toast("已清理本模组曲目：" + result.summary(), WorkshopApi.Ui.ToastType.Success);
        });
    }

    public static void showStatus() {
        runAsync("读取状态", () -> {
            int tracks = Library.countTracks();
            toast("音源：" + SourceManager.statusText() + "；映射 " + TrackStore.snapshot().size() + " 首 / "
                    + PlaylistStore.snapshot().size() + " 个歌单；SPW 曲库行 " + tracks + " 首；界面 " + LxHostUi.statusText(),
                    SourceManager.isLoaded() ? WorkshopApi.Ui.ToastType.Success : WorkshopApi.Ui.ToastType.Warning);
        });
    }

    public static void showLogPath() {
        Path file = Log.file();
        toast(file == null ? "日志尚未初始化" : "日志：" + file, WorkshopApi.Ui.ToastType.Success);
    }

    // ---------------------------------------------------------------- 内部

    private static void applyQualityToPaths() {
        runAsync("更新音质设置", () -> {
            StreamServer server = StreamServer.get();
            String baseUrl = server == null ? null : server.baseUrl();
            String quality = ConfigStore.getString("playback.json", "audio.quality", "auto").trim();
            int changed = Library.rewritePaths(baseUrl, quality);
            toast("播放音质已设为 " + (quality.isBlank() ? "auto" : quality) + "，已更新 " + changed + " 首曲目地址",
                    WorkshopApi.Ui.ToastType.Success);
        });
    }

    private static void repairReadableInternal() {
        try {
            if (Library.countUnreadable() > 0) {
                int repaired = Library.repairReadable();
                if (repaired > 0) Log.i(TAG, "已恢复 " + repaired + " 首曲目的可读状态");
            }
        } catch (Throwable t) {
            Log.d(TAG, "恢复可读状态失败：" + t);
        }
    }

    private static void runAsync(String name, ThrowingRunnable task) {
        ExecutorService executor = worker;
        if (executor == null || executor.isShutdown()) {
            toast("插件尚未启动", WorkshopApi.Ui.ToastType.Error);
            return;
        }
        executor.submit(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                Log.w(TAG, name + "失败：" + t, t);
                toast(name + "失败：" + brief(t), WorkshopApi.Ui.ToastType.Error);
            }
        });
    }

    private static void toast(String message, WorkshopApi.Ui.ToastType type) {
        try {
            WorkshopApi.ui().toast(message, type);
        } catch (Throwable ignored) {
        }
    }

    private static String brief(Throwable t) {
        if (t == null) return "未知错误";
        String msg = t.getMessage();
        String text = t.getClass().getSimpleName() + (msg == null || msg.isBlank() ? "" : "：" + msg);
        return text.length() <= 180 ? text : text.substring(0, 180) + "…";
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
