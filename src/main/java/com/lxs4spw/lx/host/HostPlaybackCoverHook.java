package com.lxs4spw.lx.host;

import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.library.Library;
import com.lxs4spw.lx.library.TrackStore;
import com.lxs4spw.lx.stream.StreamServer;
import com.xuncorp.spw.workshop.api.PluginPermission;
import com.xuncorp.spw.workshop.api.WorkshopApi;
import com.xuncorp.spw.workshop.api.hook.HookHandle;
import com.xuncorp.spw.workshop.api.hook.MethodHook;
import com.xuncorp.spw.workshop.api.hook.MethodHookParam;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.lxs4spw.lx.host.CoverDiagnostics.Event.*;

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
    private static final Pattern TRACK_ID = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern AUDIO_ENDPOINT = Pattern.compile(
            "http://127[.]0[.]0[.]1:[0-9]{1,5}/lx/([A-Za-z0-9_-]+)(?:[?#].*)?");
    private static final int DECODE_SIZE = 1024;

    private static final Object OWNER_LOCK = new Object();
    private static volatile long updateVersion;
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

        ClassLoader loader = WorkshopApi.class.getClassLoader();
        Method updateMethod;
        try {
            Class<?> monitorType = Class.forName(CLS_MONITOR, false, loader);
            Class<?> ownerType = Class.forName(CLS_OWNER, false, loader);
            Class<?> monitorKt = Class.forName(CLS_MONITOR_KT, false, loader);
            updateMethod = findUpdateImageBitmapMethod(monitorKt, monitorType, ownerType);
            imageHook = WorkshopApi.hookRegistrar()
                    .hookMethod(
                            CLS_MONITOR_KT,
                            "updateImageBitmap",
                            methodParameterTypes(updateMethod),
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
            uninstall();
            String why = "播放器封面位图 Hook 注册失败：" + HostDb.brief(t);
            HostCompatibility.set("cover-player", "播放器封面", HostCompatibility.CapabilityStatus.UNAVAILABLE, why);
            Log.w(TAG, why, t);
            return why;
        }

        try {
            binding = createBinding(loader, updateMethod);
        } catch (Throwable t) {
            uninstall();
            String why = "播放器封面解码绑定失败：" + HostDb.brief(t);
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
        HostCompatibility.set("cover-player", "播放器封面", HostCompatibility.CapabilityStatus.AVAILABLE,
                "媒体项轮询与位图状态流，updateImageBitmap " + updateMethod.getParameterCount() + " 参数"
                        + "，地址查询=" + (registryHook == null ? "未注册" : "已注册"));
        return "已注册播放器封面 Hook";
    }

    public static synchronized void uninstall() {
        HookHandle image = imageHook;
        HookHandle registry = registryHook;
        imageHook = null;
        registryHook = null;
        ExecutorService executor = coverWorker;
        coverWorker = null;
        clearActive();
        ScheduledExecutorService poller = coverPoller;
        coverPoller = null;
        binding = null;
        coverBytes = null;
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
        Log.d(TAG, "播放器封面地址已接管");
    }

    /**
     * 宿主每次写入播放器封面时都会经过这里。先保留宿主调用，再在后台用插件封面补写一次状态流。
     */
    private static void onImageUpdate(MethodHookParam param) {
        if (Boolean.TRUE.equals(SELF_UPDATE.get())) return;
        Object[] args = param.getArgs();
        if (args == null || args.length < 3 || !(args[2] instanceof String mediaId)) return;
        Object active = currentOwner;
        if (active != null && args[1] == active && mediaId.equals(loadedMediaId)) return;

        String trackId = trackIdFromMediaId(mediaId);
        if (trackId == null) {
            clearActive();
            return;
        }
        scheduleCover(mediaId, trackId);
    }

    private static void scheduleCover(String mediaId, String trackId) {
        synchronized (OWNER_LOCK) {
            ExecutorService executor = coverWorker;
            Function<String, byte[]> provider = coverBytes;
            Binding currentBinding = binding;
            if (executor == null || executor.isShutdown() || provider == null || currentBinding == null) return;

            long version = ++updateVersion;
            requestedMediaId = mediaId;
            lastCoverAttemptAt = System.currentTimeMillis();
            CoverDiagnostics diagnostics = HostCompatibility.covers();
            diagnostics.count(SCHEDULED);
            executor.submit(() -> loadAndPublish(version, mediaId, trackId, provider, currentBinding, diagnostics));
        }
        Log.d(TAG, "准备补写播放器封面");
    }

    private static boolean isCurrent(long version, String mediaId) {
        return version == updateVersion && mediaId.equals(requestedMediaId);
    }

    private static void loadAndPublish(
            long version, String mediaId, String trackId, Function<String, byte[]> provider, Binding currentBinding,
            CoverDiagnostics diagnostics) {
        CoverDiagnostics.Event stage = READ_ERROR;
        try {
            Object reused = null;
            synchronized (OWNER_LOCK) {
                if (!isCurrent(version, mediaId)) {
                    diagnostics.count(CANCELLED);
                    return;
                }
                if (mediaId.equals(loadedMediaId)) {
                    // 复用期间由任务独占位图，切歌或卸载不能提前关闭它。
                    reused = currentOwner;
                    currentOwner = null;
                    loadedMediaId = null;
                }
            }
            if (reused != null) {
                stage = WRITE_ERROR;
                if (publish(version, mediaId, reused, currentBinding)) {
                    diagnostics.count(PUBLISHED);
                    diagnostics.count(REUSED);
                } else diagnostics.count(CANCELLED);
                return;
            }

            byte[] bytes = provider.apply(trackId);
            if (!isCurrent(version, mediaId)) {
                diagnostics.count(CANCELLED);
                return;
            }
            if (bytes == null || bytes.length == 0) {
                diagnostics.count(NO_BYTES);
                Log.d(TAG, "播放器封面不可用");
                return;
            }

            stage = DECODE_ERROR;
            Object owner = currentBinding.createOwner(bytes);
            stage = WRITE_ERROR;
            if (publish(version, mediaId, owner, currentBinding)) {
                diagnostics.count(PUBLISHED);
                Log.i(TAG, "播放器封面已接管，图片 " + bytes.length + " 字节");
            } else diagnostics.count(CANCELLED);
        } catch (Throwable t) {
            if (isCurrent(version, mediaId)) {
                diagnostics.failure(stage, t);
                Log.w(TAG, "播放器封面补写失败：" + CoverDiagnostics.errorType(t));
            } else diagnostics.count(CANCELLED);
        }
    }

    /** 接管传入位图。取消或失败时释放它，写入成功后才释放上一张。 */
    private static boolean publish(long version, String mediaId, Object owner, Binding currentBinding) throws Exception {
        Object toClose = owner;
        try {
            if (!isCurrent(version, mediaId)) return false;
            currentBinding.notifyCacheChanged(owner);
            // 解码和缓存通知均可能阻塞。只把最后的宿主写入和切歌失效操作串行化。
            synchronized (OWNER_LOCK) {
                if (!isCurrent(version, mediaId)) return false;
                SELF_UPDATE.set(true);
                try {
                    currentBinding.update(owner, mediaId);
                } finally {
                    SELF_UPDATE.remove();
                }
                if (!isCurrent(version, mediaId)) return false;
                toClose = currentOwner;
                currentOwner = owner;
                loadedMediaId = mediaId;
                return true;
            }
        } finally {
            if (toClose != null) closeOwner(currentBinding, toClose);
        }
    }

    private static void clearActive() {
        Binding currentBinding;
        Object previous;
        synchronized (OWNER_LOCK) {
            ++updateVersion;
            requestedMediaId = null;
            currentBinding = binding;
            previous = currentOwner;
            currentOwner = null;
            loadedMediaId = null;
        }
        if (currentBinding != null && previous != null) closeOwner(currentBinding, previous);
    }

    private static void pollMediaItem() {
        long version = updateVersion;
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
            synchronized (OWNER_LOCK) {
                // 读取宿主状态期间可能已经切歌或热更新，不让旧的轮询结果覆盖新请求。
                if (version != updateVersion || currentBinding != binding) return;
                if (mediaId.equals(requestedMediaId) && (mediaId.equals(loadedMediaId)
                        || System.currentTimeMillis() - lastCoverAttemptAt < 15_000L)) return;
                scheduleCover(mediaId, trackId);
            }
            Log.d(TAG, "播放器媒体项已匹配插件曲目");
        } catch (Throwable t) {
            if (currentBinding == binding) HostCompatibility.covers().failure(POLL_ERROR, t);
            Log.d(TAG, "读取播放器媒体项失败（忽略）：" + CoverDiagnostics.errorType(t));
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
            invokeImageUpdate(update, monitor, owner, mediaId);
        }

        void notifyCacheChanged(Object owner) throws Exception {
            if (imageCache != null && cacheChanged != null) cacheChanged.invoke(imageCache, owner);
        }

        void close(Object owner) throws Exception {
            if (owner != null) closeOwner.invoke(owner);
        }
    }

    static void invokeImageUpdate(Method update, Object monitor, Object owner, String mediaId)
            throws ReflectiveOperationException {
        if (update.getParameterCount() == 4) {
            update.invoke(null, monitor, owner, mediaId, true);
        } else {
            update.invoke(null, monitor, owner, mediaId);
        }
    }

    static Method findUpdateImageBitmapMethod(
            Class<?> monitorKt, Class<?> monitorType, Class<?> ownerType) {
        Method match = null;
        for (Method method : monitorKt.getDeclaredMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != Void.TYPE
                    || !"updateImageBitmap".equals(method.getName()) || parameters.length < 3
                    || parameters[0] != monitorType || parameters[1] != ownerType
                    || parameters[2] != String.class) continue;
            boolean supportedArity = parameters.length == 3
                    || parameters.length == 4 && parameters[3] == boolean.class;
            if (!supportedArity) continue;
            if (match != null) {
                throw new IllegalArgumentException("updateImageBitmap signature is ambiguous");
            }
            match = method;
        }
        if (match == null) {
            throw new IllegalArgumentException("updateImageBitmap signature is missing");
        }
        try {
            match.setAccessible(true);
        } catch (Throwable ignored) { }
        return match;
    }

    static List<String> methodParameterTypes(Method method) {
        List<String> types = new java.util.ArrayList<>();
        for (Class<?> type : method.getParameterTypes()) types.add(type.getName());
        return List.copyOf(types);
    }

    private static Binding createBinding(ClassLoader loader, Method update) throws Exception {
        Class<?> ownerType = Class.forName(CLS_OWNER, false, loader);
        Class<?> bitmapType = Class.forName("org.jetbrains.skia.Bitmap", false, loader);
        Class<?> monitorType = Class.forName(CLS_MONITOR, false, loader);
        Class<?> imageBitmapType = Class.forName("androidx.compose.ui.graphics.ImageBitmap", false, loader);
        Class<?> utilType = Class.forName("com.xuncorp.voxzen.util.ImageBitmapUtil", false, loader);
        Class<?> skiaAssetType = Class.forName("androidx.compose.ui.graphics.SkiaImageAsset_skikoKt", false, loader);
        Class<?> cacheKtType = Class.forName("com.xuncorp.voxzen.image.ScaledImageBitmapCacheKt", false, loader);
        Class<?> mediaType = Class.forName("com.xuncorp.pisces.PiscesMediaItem", false, loader);

        Object monitor = monitorType.getField("INSTANCE").get(null);
        Object imageUtil = utilType.getField("INSTANCE").get(null);
        Object imageCache = cacheKtType.getMethod("getSharedScaledImageBitmapCache").invoke(null);
        Method getMediaItem = monitorType.getMethod("getMediaItem");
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

    private static void closeOwner(Binding currentBinding, Object owner) {
        try {
            currentBinding.close(owner);
        } catch (Throwable t) {
            Log.d(TAG, "释放播放器封面位图失败：" + t);
        }
    }

    /** 将插件队列或已映射的曲库 ID 转成回环封面地址。 */
    static String coverUrlForMediaId(String baseUrl, String mediaId) {
        String trackId = trackIdFromMediaId(mediaId);
        if (baseUrl == null || baseUrl.isBlank() || trackId == null) return null;
        return baseUrl + "/cover/" + trackId;
    }

    static MediaKey extractMediaKey(List<String> values) {
        if (values == null || values.isEmpty()) return null;
        String explicitId = null;
        String endpoint = null;
        String trackId = null;
        for (String text : values) {
            if (explicitId == null && trackIdFromMediaId(text) != null) explicitId = text;
            if (trackId == null) {
                trackId = trackIdFromEndpoint(text);
                if (trackId != null) endpoint = text;
            }
        }

        if (trackId == null) {
            trackId = trackIdFromMediaId(explicitId);
        } else {
            // 反射读到的字符串还包括标题等字段，不能将另一首歌的 ID 和当前流地址拼在一起。
            String queueId = MEDIA_ID_PREFIX + trackId;
            String libraryId = Library.ID_PREFIX + trackId;
            explicitId = values.contains(queueId) ? queueId : values.contains(libraryId) ? libraryId : null;
        }
        if (trackId == null) return null;

        String mediaId = explicitId;
        if (mediaId == null) {
            for (String text : values) {
                if (text != null && !text.startsWith(MEDIA_ID_PREFIX) && !text.startsWith(Library.ID_PREFIX)
                        && !text.contains("://") && text.contains(trackId)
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
        StreamServer server = StreamServer.get();
        if (server != null && !server.owns(value)) return null;
        var match = AUDIO_ENDPOINT.matcher(value);
        return match.matches() ? match.group(1) : null;
    }

    static String trackIdFromMediaId(String mediaId) {
        if (mediaId == null) return null;
        // HostQueue 试听使用 lx:，Library 同步到宿主的曲目使用 lx-，下载后可能没有回环地址。
        boolean library = mediaId.startsWith(Library.ID_PREFIX);
        if (!library && !mediaId.startsWith(MEDIA_ID_PREFIX)) return null;
        String trackId = mediaId.substring(library ? Library.ID_PREFIX.length() : MEDIA_ID_PREFIX.length());
        if (!TRACK_ID.matcher(trackId).matches()) return null;
        return !library || TrackStore.get(trackId) != null ? trackId : null;
    }
}
