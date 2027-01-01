// Adapted from syc0000000/spw-navidrome-connector (MIT); see THIRD_PARTY_NOTICES.md.
package com.lxs4spw.lx.host;

import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.stream.StreamServer;
import com.xuncorp.spw.workshop.api.PluginPermission;
import com.xuncorp.spw.workshop.api.WorkshopApi;
import com.xuncorp.spw.workshop.api.hook.HookHandle;
import com.xuncorp.spw.workshop.api.hook.MethodHook;
import com.xuncorp.spw.workshop.api.hook.MethodHookParam;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.function.Function;

import static com.lxs4spw.lx.host.CoverDiagnostics.Event.*;

/**
 * 列表行（以及其它走 {@code AudioCover} 的界面）封面的接入。
 *
 * <p>1.21 优先保留宿主的 AudioCover 取图工厂，由 HostCoverImageLoaderHook 把插件字节交给 Coil。没有该工厂时才映射插件封面地址。
 * 1.20 的行封面走 Coil 3：{@code DesktopAudioCoverFetcher$Factory.create(AudioCover, Options, ImageLoader)}
 * 造出取流器；取流器先读自己的磁盘缓存，未命中就调用字段 {@code readCover}
 * （一个 {@code Function2<Vri, Continuation, skia.Data>}）从音频文件里读内嵌图，再由宿主自己解码、按请求尺寸缩放、写缓存。
 *
 * <p>远程流的 {@code path} 是 http 地址，宿主读不到内嵌图，于是显示占位图。这里用官方 Hook API
 * 只挂 <b>一个公开、非 suspend</b> 的方法 {@code Factory.create}：当请求的 {@code AudioCover} 属于本插件的曲目时，
 * 把返回取流器的 {@code readCover} 换成我们的 lambda，直接把封面字节交给宿主——<b>解码、缩放、缓存写入、
 * 负缓存处理全部仍由宿主完成</b>，插件不碰宿主的缓存文件，也不改 UI。
 *
 * <p>Hook 必须在插件 {@code start()} 线程注册（宿主约定）；回调里只做内存/磁盘读与短超时取图，绝不抛异常。
 */
public final class HostCoverHook {

    private static final String TAG = "cover-hook";
    private static final String CLS_FACTORY = "com.xuncorp.voxzen.image.DesktopAudioCoverFetcher$Factory";
    private static final String CLS_AUDIO_COVER = "com.xuncorp.voxzen.image.AudioCover";
    private static final String CLS_OPTIONS = "coil3.request.Options";
    private static final String CLS_IMAGE_LOADER = "coil3.ImageLoader";

    private static volatile HookHandle handle;
    private static volatile HostCoverImageLoaderHook imageLoaderHandle;
    /** songId → 封面字节（由 Sync 提供；未就绪时返回 null）。 */
    private static volatile Function<String, byte[]> coverBytes;

    private HostCoverHook() {}

    /** 在插件 start() 线程调用：注册 Hook（幂等）。返回一行中文摘要。 */
    public static synchronized String install(Function<String, byte[]> coverProvider) {
        coverBytes = coverProvider;
        if (installed()) return "行封面 Hook 已注册";
        if (!WorkshopApi.manager().isPermissionGranted(PluginPermission.CLASS_TRANSFORM)) {
            HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.UNAVAILABLE, "缺少界面修改权限");
            return "未授予「允许修改应用行为与界面」，行封面保持占位图";
        }
        CoverDiagnostics diagnostics = HostCompatibility.covers();
        Throwable legacyFailure;
        try {
            Class.forName(CLS_FACTORY, false, WorkshopApi.class.getClassLoader());
            handle = WorkshopApi.hookRegistrar()
                    .hookMethod(
                            CLS_FACTORY,
                            "create",
                            List.of(CLS_AUDIO_COVER, CLS_OPTIONS, CLS_IMAGE_LOADER),
                            new MethodHook(100) {
                                @Override
                                public void after(MethodHookParam param) {
                                    try {
                                        onCreate(param, diagnostics);
                                    } catch (Throwable t) {
                                        diagnostics.failure(LEGACY_ERROR, t);
                                        Log.d(TAG, "行封面补图失败（忽略）：" + CoverDiagnostics.errorType(t));
                                    }
                                }
                            });
            diagnostics.legacyRegistration(null);
            Log.i(TAG, "已注册行封面 Hook：" + CLS_FACTORY + "#create");
            HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.AVAILABLE, "DesktopAudioCoverFetcher Hook");
            return "已注册行封面 Hook";
        } catch (Throwable t) {
            legacyFailure = t;
            diagnostics.legacyRegistration(t);
        }

        try {
            imageLoaderHandle = HostCoverImageLoaderHook.install(id -> {
                Function<String, byte[]> provider = coverBytes;
                return provider == null ? null : provider.apply(id);
            });
            return "已注册 1.21 行封面加载器 Hook";
        } catch (Throwable fallbackFailure) {
            diagnostics.getterRegistration(fallbackFailure);
            String why = "行封面 Hook 注册失败：" + CoverDiagnostics.errorType(fallbackFailure)
                    + "；旧入口：" + CoverDiagnostics.errorType(legacyFailure);
            Log.w(TAG, why, fallbackFailure);
            HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.UNAVAILABLE, why);
            return why;
        }
    }

    public static synchronized void uninstall() {
        HookHandle h = handle;
        HostCoverImageLoaderHook imageLoader = imageLoaderHandle;
        handle = null;
        imageLoaderHandle = null;
        coverBytes = null;
        if (h != null) {
            try {
                h.unhook();
            } catch (Throwable t) {
                Log.w(TAG, "移除行封面 Hook 失败：" + HostDb.brief(t));
            }
        }
        if (imageLoader != null) {
            try {
                imageLoader.unhook();
            } catch (Throwable t) {
                Log.w(TAG, "移除 1.21 行封面加载器 Hook 失败：" + HostDb.brief(t));
            }
        }
    }

    /** Hook 是否已注册。 */
    public static boolean installed() {
        return handle != null || imageLoaderHandle != null;
    }

    // ------------------------------------------------------------------ Hook 回调（宿主 Coil 线程）

    private static void onCreate(MethodHookParam param, CoverDiagnostics diagnostics) throws Exception {
        Object[] args = param.getArgs();
        diagnostics.row(LEGACY, args == null || args.length == 0 ? null : args[0], null);
        if (args == null || args.length < 1 || args[0] == null) return;
        Object fetcher = param.getResult();
        if (fetcher == null) return;

        StreamServer server = StreamServer.get();
        String path = pathOf(args[0]);
        String base = server == null ? null : server.baseUrl();
        String songId = oursSongId(path, base);
        diagnostics.path(path, base, songId != null);
        if (songId == null) {
            return;
        }

        diagnostics.count(LEGACY_LX);
        Field readCover = fetcher.getClass().getDeclaredField("readCover");
        setField(fetcher, readCover, coverReader(fetcher.getClass().getClassLoader(), songId, diagnostics));
        Log.d(TAG, "已接管行封面读取");
    }

    /** 我们的 readCover：返回 skia Data（宿主据此解码缩放）；没有图就返回 null（宿主按无封面处理）。 */
    private static Object coverReader(ClassLoader loader, String songId, CoverDiagnostics diagnostics) {
        Class<?> function2 = load(loader, "kotlin.jvm.functions.Function2");
        if (function2 == null) return null;
        return Proxy.newProxyInstance(loader, new Class<?>[] {function2}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "equals":
                    return args != null && args.length > 0 && proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "spw-lx-readCover";
                case "invoke":
                    break;
                default:
                    return null;
            }
            diagnostics.count(LEGACY_READ);
            try {
                Object data = skiaData(loader, songId);
                if (data != null) diagnostics.count(LEGACY_DATA);
                return data;
            } catch (Throwable t) {
                diagnostics.failure(LEGACY_ERROR, t);
                Log.d(TAG, "行封面读取失败：" + CoverDiagnostics.errorType(t));
                return null;
            }
        });
    }

    private static Object skiaData(ClassLoader loader, String songId) throws Exception {
        Function<String, byte[]> provider = coverBytes;
        if (provider == null) return null;
        byte[] bytes = provider.apply(songId);
        if (bytes == null || bytes.length == 0) return null;
        Class<?> dataCls = load(loader, "org.jetbrains.skia.Data");
        if (dataCls == null) return null;
        Object companion = dataCls.getField("Companion").get(null);
        Method make = companion.getClass().getMethod("makeFromBytes", byte[].class, int.class, int.class);
        make.setAccessible(true);
        return make.invoke(companion, bytes, 0, bytes.length);
    }

    // ------------------------------------------------------------------ 形状解析

    /** AudioCover → Vri → 路径字符串（成员名被混淆，按形状找）。 */
    static String pathOf(Object audioCover) throws ReflectiveOperationException {
        Method getVri = null;
        for (Method m : audioCover.getClass().getMethods()) {
            if (m.getParameterCount() == 0 && m.getName().startsWith("getVri")) {
                getVri = m;
                break;
            }
        }
        Object vri = null;
        if (getVri != null) {
            vri = getVri.invoke(audioCover);
        } else {
            // 1.21 优化后的模型可能没有保留 Kotlin getter，按声明类型读取 Vri。
            for (Field field : audioCover.getClass().getDeclaredFields()) {
                if (field.getType().getName().equals("com.xuncorp.spc.v.Vri")
                        && !java.lang.reflect.Modifier.isStatic(field.getModifiers()) && field.trySetAccessible()) {
                    vri = field.get(audioCover);
                    break;
                }
            }
        }
        return pathOfVri(vri);
    }

    static String pathOfVri(Object vri) throws ReflectiveOperationException {
        if (vri == null) return null;
        if (vri instanceof String text) return text;
        for (Method m : vri.getClass().getMethods()) {
            if (m.getParameterCount() != 0 || m.getReturnType() != String.class) continue;
            if ("toString".equals(m.getName())) continue;
            Object value = m.invoke(vri);
            if (value instanceof String s && !s.isEmpty()) return s;
        }
        return vri.toString();
    }

    /** 接受插件媒体 ID、当前会话的回环地址和已登记的本地映射。 */
    static String oursSongId(String path, String base) {
        if (path == null) return null;
        String mediaTrack = HostPlaybackCoverHook.trackIdFromMediaId(path);
        if (mediaTrack != null) return mediaTrack;
        if (base != null && !base.isBlank()) {
            String prefix = path.startsWith(base + "/lx/") ? base + "/lx/"
                    : path.startsWith(base + "/cover/") ? base + "/cover/" : null;
            if (prefix != null) {
                String id = path.substring(prefix.length());
                int query = id.indexOf('?');
                if (query >= 0) id = id.substring(0, query);
                return HostPlaybackCoverHook.trackIdFromMediaId("lx:" + id);
            }
        }
        if (path.startsWith("http:") || path.startsWith("https:")) return null;
        return com.lxs4spw.lx.library.TrackStore.coverIdForLocalPath(path);
    }

    private static void setField(Object owner, Field field, Object value) throws Exception {
        try {
            field.setAccessible(true);
            field.set(owner, value);
            return;
        } catch (Throwable reflectionFailed) {
            // final 实例字段在个别运行时会被拒；退到 Unsafe
        }
        Class<?> unsafeCls = Class.forName("sun.misc.Unsafe");
        Field theUnsafe = unsafeCls.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        Method offset = unsafeCls.getMethod("objectFieldOffset", Field.class);
        Method put = unsafeCls.getMethod("putObject", Object.class, long.class, Object.class);
        put.invoke(unsafe, owner, offset.invoke(unsafe, field), value);
    }

    private static Class<?> load(ClassLoader loader, String name) {
        try {
            return Class.forName(name, false, loader);
        } catch (Throwable t) {
            return null;
        }
    }
}
