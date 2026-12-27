package com.lxs4spw.lx.host;

import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.stream.StreamServer;
import com.xuncorp.spw.workshop.api.PluginPermission;
import com.xuncorp.spw.workshop.api.WorkshopApi;
import com.xuncorp.spw.workshop.api.hook.HookHandle;
import com.xuncorp.spw.workshop.api.hook.MethodHook;
import com.xuncorp.spw.workshop.api.hook.MethodHookParam;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * 底部播放器与全屏播放页的封面接入。
 *
 * <p>播放器最终通过 {@code PlaybackMonitorKt.updateImageBitmap} 写入封面状态流。宿主在调用前可能只拿到占位图，
 * 这里保留原调用，同时在后台读取插件封面、解码为宿主位图，再以同一媒体 ID 写入封面流。界面、尺寸适配和缓存仍由
 * SPW 自己处理，插件不直接修改 Compose 状态。
 */
public final class HostPlaybackCoverHook {

    private static final String TAG = "playback-cover-hook";
    private static final String CLS_CAST_MEDIA_REGISTRY = "com.xuncorp.voxzen.cast.CastMediaRegistry";
    private static final String CLS_MONITOR_KT = "com.xuncorp.voxzen.service.PlaybackMonitorKt";
    private static final String CLS_MONITOR = "com.xuncorp.voxzen.service.PlaybackMonitor";
    private static final String CLS_OWNER = "com.xuncorp.voxzen.image.RefCountedImageBitmap";
    private static final String MEDIA_ID_PREFIX = "lx:";
    private static final int DECODE_SIZE = 1024;

    private static final Object OWNER_LOCK = new Object();
    private static final AtomicLong UPDATE_VERSION = new AtomicLong();
    private static final ThreadLocal<Boolean> SELF_UPDATE = ThreadLocal.withInitial(() -> false);

    private static volatile HookHandle registryHook;
    private static volatile HookHandle imageHook;
    private static volatile Function<String, byte[]> coverBytes;
    private static volatile ExecutorService coverWorker;
    private static volatile ScheduledExecutorService coverPoller;
    private static volatile Binding binding;
    private static volatile String requestedMediaId;
    private static volatile String loadedMediaId;
    private static volatile Object currentOwner;
    private static volatile String observedMediaId;
    private static volatile long lastCoverAttemptAt;
    private static volatile long lastMediaMissingLogAt;

    private HostPlaybackCoverHook() {}

    /** 在插件 start() 线程调用。 */
    public static synchronized String install(Function<String, byte[]> provider) {
        coverBytes = provider;
        if (imageHook != null) return "播放器封面 Hook 已注册";
        if (!WorkshopApi.manager().isPermissionGranted(PluginPermission.CLASS_TRANSFORM)) {
            HostCompatibility.set("cover-player", "播放器封面", HostCompatibility.CapabilityStatus.UNAVAILABLE, "缺少界面修改权限");
            return "未授予「允许修改应用行为与界面」，播放器封面保持占位图";
        }

        List<String> notes = new java.util.ArrayList<>();
        if (registryHook == null) {
            try {
                registryHook = WorkshopApi.hookRegistrar()
                        .hookMethod(
                                CLS_CAST_MEDIA_REGISTRY,
                                "coverUrlFor",
                                List.of("java.lang.String"),
                                new MethodHook(100) {
                                    @Override
                                    public void before(MethodHookParam param) {
                                        try {
                                            onCoverLookup(param);
                                        } catch (Throwable t) {
                                            Log.d(TAG, "播放器封面地址查询失败（忽略）：" + t);
                                        }
                                    }
                                });
                notes.add("封面地址查询");
            } catch (Throwable t) {
                Log.d(TAG, "播放器封面地址查询 Hook 未注册：" + HostDb.brief(t));
            }
        }

        try {
            imageHook = WorkshopApi.hookRegistrar()
                    .hookMethod(
                            CLS_MONITOR_KT,
                            "updateImageBitmap",
                            List.of(CLS_MONITOR, CLS_OWNER, "java.lang.String"),
                            new MethodHook(100) {
                                @Override
                                public void before(MethodHookParam param) {
                                    try {
                                        onImageUpdate(param);
                                    } catch (Throwable t) {
                                        Log.d(TAG, "播放器封面更新监听失败（忽略）：" + t);
                                    }
                                }
                            });
        } catch (Throwable t) {
            String why = "播放器封面位图 Hook 注册失败：" + HostDb.brief(t);
            HostCompatibility.set("cover-player", "播放器封面", HostCompatibility.CapabilityStatus.UNAVAILABLE, why);
            Log.w(TAG, why, t);
            return why;
        }

        ExecutorService executor = coverWorker;
        if (executor == null || executor.isShutdown()) {
            coverWorker = Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "spw-lx-playback-cover");
                thread.setDaemon(true);
                return thread;
            });
        }
        try {
            binding = createBinding(HostPlaybackCoverHook.class.getClassLoader());
        } catch (Throwable t) {
            if (imageHook != null) imageHook.unhook();
            imageHook = null;
            if (registryHook != null) {
                registryHook.unhook();
                registryHook = null;
            }
            String why = "播放器封面解码绑定失败：" + HostDb.brief(t);
            HostCompatibility.set("cover-player", "播放器封面", HostCompatibility.CapabilityStatus.UNAVAILABLE, why);
            Log.w(TAG, why, t);
            return why;
        }
        ScheduledExecutorService poller = coverPoller;
        if (poller == null || poller.isShutdown()) {
            coverPoller = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "spw-lx-playback-cover-poll");
                thread.setDaemon(true);
                return thread;
            });
            coverPoller.scheduleWithFixedDelay(HostPlaybackCoverHook::pollMediaItem, 0, 1, TimeUnit.SECONDS);
        }

        Log.i(TAG, "已注册播放器封面 Hook：位图状态流" + (notes.isEmpty() ? "" : "、地址查询"));
        HostCompatibility.set("cover-player", "播放器封面", HostCompatibility.CapabilityStatus.AVAILABLE, "媒体项轮询与位图状态流");
        return "已注册播放器封面 Hook";
    }

    public static synchronized void uninstall() {
        HookHandle image = imageHook;
        HookHandle registry = registryHook;
        imageHook = null;
        registryHook = null;
        clearActive();
        ExecutorService executor = coverWorker;
        ScheduledExecutorService poller = coverPoller;
        coverPoller = null;
        coverWorker = null;
        binding = null;
        if (executor != null) executor.shutdownNow();
        if (poller != null) poller.shutdownNow();
        if (image != null) {
            try {
                image.unhook();
            } catch (Throwable t) {
                Log.w(TAG, "移除播放器封面位图 Hook 失败：" + HostDb.brief(t));
            }
        }
        if (registry != null) {
            try {
                registry.unhook();
            } catch (Throwable t) {
                Log.w(TAG, "移除播放器封面地址 Hook 失败：" + HostDb.brief(t));
            }
        }
    }

    public static boolean installed() {
        return imageHook != null;
    }

    // ------------------------------------------------------------------ Hook 回调

    private static void onCoverLookup(MethodHookParam param) {
        Object[] args = param.getArgs();
        if (args == null || args.length < 1 || !(args[0] instanceof String mediaId)) return;
        StreamServer server = StreamServer.get();
        String url = coverUrlForMediaId(server == null ? null : server.baseUrl(), mediaId);
        if (url == null) return;
        param.setResult(url);
        Log.d(TAG, "播放器封面地址已接管：" + mediaId);
    }

    /**
     * 宿主每次写入播放器封面时都会经过这里。先保留宿主调用，再在后台用插件封面补写一次状态流。
     */
    private static void onImageUpdate(MethodHookParam param) {
        if (Boolean.TRUE.equals(SELF_UPDATE.get())) return;
        Object[] args = param.getArgs();
        if (args == null || args.length < 3 || !(args[2] instanceof String mediaId)) return;
        if (currentOwner != null && args[1] == currentOwner) return;

        String trackId = trackIdFromMediaId(mediaId);
        if (trackId == null) {
            clearActive();
            return;
        }
        scheduleCover(mediaId, trackId);
    }

    private static void scheduleCover(String mediaId, String trackId) {
        ExecutorService executor = coverWorker;
        Function<String, byte[]> provider = coverBytes;
        Binding currentBinding = binding;
        if (executor == null || executor.isShutdown() || provider == null || currentBinding == null) return;

        long version = UPDATE_VERSION.incrementAndGet();
        requestedMediaId = mediaId;
        observedMediaId = mediaId;
        lastCoverAttemptAt = System.currentTimeMillis();
        Log.d(TAG, "准备补写播放器封面：" + mediaId);
        executor.submit(() -> loadAndPublish(version, mediaId, trackId, provider, currentBinding));
    }

    private static void loadAndPublish(
            long version, String mediaId, String trackId, Function<String, byte[]> provider, Binding currentBinding) {
        try {
            if (version != UPDATE_VERSION.get() || !mediaId.equals(requestedMediaId)) return;

            Object reused;
            synchronized (OWNER_LOCK) {
                reused = currentOwner;
                if (!mediaId.equals(loadedMediaId)) reused = null;
            }
            if (reused != null) {
                publish(version, mediaId, reused, currentBinding);
                return;
            }

            byte[] bytes = provider.apply(trackId);
            if (bytes == null || bytes.length == 0) {
                Log.d(TAG, "播放器封面不可用：" + mediaId);
                return;
            }
            if (version != UPDATE_VERSION.get() || !mediaId.equals(requestedMediaId)) return;

            Object owner = createOwner(currentBinding, bytes);
            publish(version, mediaId, owner, currentBinding);
            Log.i(TAG, "播放器封面已接管：" + mediaId + "，图片 " + bytes.length + " 字节");
        } catch (Throwable t) {
            Log.w(TAG, "播放器封面补写失败（" + mediaId + "）：" + HostDb.brief(t));
        }
    }

    private static void publish(long version, String mediaId, Object owner, Binding currentBinding) throws Exception {
        Object previous;
        synchronized (OWNER_LOCK) {
            if (version != UPDATE_VERSION.get() || !mediaId.equals(requestedMediaId)) return;
            previous = currentOwner;
            currentOwner = owner;
            loadedMediaId = mediaId;
        }

        try {
            currentBinding.notifyCacheChanged(owner);
            SELF_UPDATE.set(true);
            currentBinding.update(owner, mediaId);
        } catch (Throwable t) {
            synchronized (OWNER_LOCK) {
                if (currentOwner == owner) {
                    currentOwner = previous == owner ? null : previous;
                    loadedMediaId = null;
                }
            }
            if (previous != owner) closeOwner(currentBinding, owner);
            throw t;
        } finally {
            SELF_UPDATE.set(false);
        }

        if (previous != null && previous != owner) closeOwner(currentBinding, previous);
    }

    private static void clearActive() {
        UPDATE_VERSION.incrementAndGet();
        requestedMediaId = null;
        Binding currentBinding = binding;
        Object previous;
        synchronized (OWNER_LOCK) {
            previous = currentOwner;
            currentOwner = null;
            loadedMediaId = null;
        }
        if (currentBinding != null) closeOwner(currentBinding, previous);
    }

    private static void pollMediaItem() {
        Binding currentBinding = binding;
        if (currentBinding == null) return;
        try {
            MediaKey key = currentBinding.mediaKey();
            if (key == null) {
                long now = System.currentTimeMillis();
                if (now - lastMediaMissingLogAt >= 10_000L) {
                    lastMediaMissingLogAt = now;
                    Log.d(TAG, "播放器媒体项尚未就绪");
                }
                return;
            }

            String mediaId = key.mediaId();
            String trackId = key.trackId();
            long now = System.currentTimeMillis();
            if (mediaId.equals(observedMediaId)) {
                if (mediaId.equals(loadedMediaId) || now - lastCoverAttemptAt < 15_000L) return;
            }
            observedMediaId = mediaId;
            lastCoverAttemptAt = now;
            Log.d(TAG, "播放器媒体项：" + key);

            scheduleCover(mediaId, trackId);
        } catch (Throwable t) {
            Log.d(TAG, "读取播放器媒体项失败（忽略）：" + t);
        }
    }

    // ------------------------------------------------------------------ 反射绑定

    record MediaKey(String mediaId, String trackId, List<String> values) {}

    private record Binding(
            Constructor<?> ownerConstructor,
            Method closeOwner,
            Method decode,
            Object decodeOwner,
            Method asSkiaBitmap,
            Object monitor,
            Method update,
            Object imageCache,
            Method cacheChanged,
            Method getMediaItem,
            Method stateValue,
            List<Method> mediaGetters) {

        Object createOwner(byte[] bytes) throws Exception {
            Object image = decode.invoke(decodeOwner, bytes, DECODE_SIZE, DECODE_SIZE, true);
            Object bitmap = asSkiaBitmap.invoke(null, image);
            return ownerConstructor.newInstance(bitmap);
        }

        MediaKey mediaKey() throws Exception {
            Object state = getMediaItem.invoke(monitor);
            if (state == null) return null;
            Object item = stateValue.invoke(state);
            if (item == null) return null;

            List<String> values = new java.util.ArrayList<>();
            for (Method getter : mediaGetters) {
                Object raw = getter.invoke(item);
                if (raw instanceof String text && !text.isBlank()) values.add(text);
            }
            return extractMediaKey(values);
        }

        void update(Object owner, String mediaId) throws Exception {
            update.invoke(null, monitor, owner, mediaId);
        }

        void notifyCacheChanged(Object owner) throws Exception {
            if (imageCache != null && cacheChanged != null) cacheChanged.invoke(imageCache, owner);
        }

        void close(Object owner) throws Exception {
            if (owner != null) closeOwner.invoke(owner);
        }
    }

    private static Binding createBinding(ClassLoader loader) throws Exception {
        Class<?> ownerType = Class.forName(CLS_OWNER, false, loader);
        Class<?> bitmapType = Class.forName("org.jetbrains.skia.Bitmap", false, loader);
        Class<?> monitorType = Class.forName(CLS_MONITOR, false, loader);
        Class<?> imageBitmapType = Class.forName("androidx.compose.ui.graphics.ImageBitmap", false, loader);
        Class<?> monitorKt = Class.forName(CLS_MONITOR_KT, false, loader);
        Class<?> utilType = Class.forName("com.xuncorp.voxzen.util.ImageBitmapUtil", false, loader);
        Class<?> skiaAssetType = Class.forName("androidx.compose.ui.graphics.SkiaImageAsset_skikoKt", false, loader);
        Class<?> cacheKtType = Class.forName("com.xuncorp.voxzen.image.ScaledImageBitmapCacheKt", false, loader);
        Class<?> mediaType = Class.forName("com.xuncorp.pisces.PiscesMediaItem", false, loader);

        Object monitor = monitorType.getField("INSTANCE").get(null);
        Object imageUtil = utilType.getField("INSTANCE").get(null);
        Object imageCache = cacheKtType.getMethod("getSharedScaledImageBitmapCache").invoke(null);
        Method update = monitorKt.getMethod("updateImageBitmap", monitorType, ownerType, String.class);
        Method getMediaItem = monitorType.getMethod("getMediaItem");
        Object mediaState = getMediaItem.invoke(monitor);
        Class<?> stateFlowType = Class.forName("kotlinx.coroutines.flow.StateFlow", false, loader);
        Method stateValue = stateFlowType.getMethod("getValue");
        List<Method> mediaGetters = new java.util.ArrayList<>();
        for (Method method : mediaType.getMethods()) {
            if (method.getParameterCount() == 0 && method.getReturnType() == String.class
                    && !"toString".equals(method.getName())) mediaGetters.add(method);
        }
        Method decode = utilType.getMethod("decodeToExactSize", byte[].class, int.class, int.class, boolean.class);
        Method asSkia = skiaAssetType.getMethod("asSkiaBitmap", imageBitmapType);
        Method cacheChanged = imageCache == null ? null : imageCache.getClass().getMethod("onSourceChanged", ownerType);
        return new Binding(ownerType.getConstructor(bitmapType), ownerType.getMethod("close"), decode, imageUtil,
                asSkia, monitor, update, imageCache, cacheChanged, getMediaItem, stateValue, List.copyOf(mediaGetters));
    }

    private static Object createOwner(Binding currentBinding, byte[] bytes) throws Exception {
        return currentBinding.createOwner(bytes);
    }

    private static void closeOwner(Binding currentBinding, Object owner) {
        try {
            currentBinding.close(owner);
        } catch (Throwable t) {
            Log.d(TAG, "释放播放器封面位图失败：" + t);
        }
    }

    /** 将 {@code lx:<trackId>} 转成插件回环封面地址；其它媒体项返回 null。 */
    static String coverUrlForMediaId(String baseUrl, String mediaId) {
        String trackId = trackIdFromMediaId(mediaId);
        if (baseUrl == null || baseUrl.isBlank() || trackId == null) return null;
        return baseUrl + "/cover/" + trackId;
    }

    static MediaKey extractMediaKey(List<String> values) {
        if (values == null || values.isEmpty()) return null;
        String explicitId = null;
        String endpoint = null;
        for (String text : values) {
            if (explicitId == null && text != null && text.startsWith(MEDIA_ID_PREFIX)) explicitId = text;
            if (endpoint == null && text != null && text.contains("/lx/")) endpoint = text;
        }

        String trackId = trackIdFromEndpoint(endpoint);
        if (trackId == null) trackId = trackIdFromMediaId(explicitId);
        if (trackId == null) return null;

        String mediaId = explicitId;
        if (mediaId == null) {
            for (String text : values) {
                if (text != null && !text.contains("://") && text.contains(trackId)
                        && text.length() <= trackId.length() + 8) {
                    mediaId = text;
                    break;
                }
            }
        }
        if (mediaId == null) mediaId = endpoint == null ? trackId : endpoint;
        return new MediaKey(mediaId, trackId, List.copyOf(values));
    }

    static String trackIdFromEndpoint(String value) {
        if (value == null) return null;
        int start = value.indexOf("/lx/");
        if (start < 0) return null;
        String trackId = value.substring(start + 4);
        int end = trackId.length();
        for (char marker : new char[] {'?', '#', '/'}) {
            int index = trackId.indexOf(marker);
            if (index >= 0 && index < end) end = index;
        }
        if (end < trackId.length()) trackId = trackId.substring(0, end);
        return trackId.isBlank() ? null : trackId;
    }

    static String trackIdFromMediaId(String mediaId) {
        if (mediaId == null || !mediaId.startsWith(MEDIA_ID_PREFIX)) return null;
        String trackId = mediaId.substring(MEDIA_ID_PREFIX.length());
        if (trackId.isBlank() || trackId.indexOf('/') >= 0 || trackId.indexOf('?') >= 0 || trackId.indexOf('#') >= 0) {
            return null;
        }
        return trackId;
    }
}
