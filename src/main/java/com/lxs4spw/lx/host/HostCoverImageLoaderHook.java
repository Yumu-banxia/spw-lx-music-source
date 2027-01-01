package com.lxs4spw.lx.host;

import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.stream.StreamServer;
import com.xuncorp.spw.workshop.api.WorkshopApi;
import com.xuncorp.spw.workshop.api.hook.HookHandle;
import com.xuncorp.spw.workshop.api.hook.MethodHook;
import com.xuncorp.spw.workshop.api.hook.MethodHookParam;
import kotlin.Pair;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.internal.Reflection;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static com.lxs4spw.lx.host.CoverDiagnostics.Event.*;

/** SPW 1.21 使用共享的 Coil 加载器。优先替换 AudioCover 工厂，缺失时才增加地址映射。 */
final class HostCoverImageLoaderHook {
    private static final String TAG = "cover-hook";
    private static final String LOADER_KT = "com.xuncorp.voxzen.image.CoverImageLoader_desktopKt";
    private static final String AUDIO_FACTORY =
            "com.xuncorp.voxzen.image.AudioCoverReader_desktopKt$encodedAudioCoverFetcherFactory$1";
    private final Class<?> coverType;
    private final Class<?> uriType;
    private final CoverDiagnostics diagnostics = HostCompatibility.covers();
    private HookHandle handle;
    private volatile Object currentLoader;
    private volatile MapperRegistration mapperRegistration;
    private volatile FetcherRegistration fetcherRegistration;
    private Function<String, byte[]> coverBytes;
    private Boolean lastMappingSucceeded;
    private volatile boolean closed;
    private boolean nativeFactoryAvailable;
    private boolean factorySeen;
    private boolean mapperSeen;

    HostCoverImageLoaderHook(Class<?> coverType, Class<?> uriType) {
        this(coverType, uriType, false);
    }

    HostCoverImageLoaderHook(Class<?> coverType, Class<?> uriType, boolean nativeFactoryAvailable) {
        this.coverType = coverType;
        this.uriType = uriType;
        this.nativeFactoryAvailable = nativeFactoryAvailable;
    }

    static HostCoverImageLoaderHook install(Function<String, byte[]> provider) throws Exception {
        ClassLoader loader = WorkshopApi.class.getClassLoader();
        Method getter = Class.forName(LOADER_KT, false, loader).getMethod("getCoverImageLoader");
        var hook = new HostCoverImageLoaderHook(
                Class.forName("com.xuncorp.voxzen.image.AudioCover", false, loader),
                Class.forName("coil3.Uri", false, loader));
        hook.coverBytes = provider;
        hook.handle = WorkshopApi.hookRegistrar().hookMethod(LOADER_KT, getter.getName(), List.of(),
                new MethodHook(100) {
                    @Override
                    public void after(MethodHookParam param) {
                        if (hook.closed) return;
                        hook.diagnostics.count(GETTER);
                        if (param.getThrowable() == null) hook.onLoader(param.getResult());
                        else hook.diagnostics.failure(LOADER_ERROR, param.getThrowable());
                    }
                });
        hook.diagnostics.getterRegistration(null);
        try {
            Class.forName(AUDIO_FACTORY, false, loader);
            hook.nativeFactoryAvailable = true;
            hook.diagnostics.factoryRegistration(null);
        } catch (ClassNotFoundException | LinkageError e) {
            hook.nativeFactoryAvailable = false;
            hook.diagnostics.factoryRegistration(e);
        }
        try {
            hook.onLoader(getter.invoke(null));
        } catch (ReflectiveOperationException | LinkageError e) {
            hook.diagnostics.failure(LOADER_ERROR, e);
            hook.onLoader(null);
        }
        return hook;
    }

    synchronized void onLoader(Object loader) {
        if (closed) return;
        if (loader == null) {
            diagnostics.count(NO_LOADER);
            if (currentLoader == null) {
                HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.DEGRADED,
                        "等待宿主封面加载器");
            }
            return;
        }
        if (loader == currentLoader) return;
        diagnostics.loader(loader, coverType);
        try {
            detach();
            currentLoader = loader;
            if (nativeFactoryAvailable) {
                fetcherRegistration = registerFetcher(loader);
            }
            if (fetcherRegistration != null) {
                HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.AVAILABLE,
                        "AudioCover 工厂已替换，等待字节交付");
                return;
            }
            mapperRegistration = registerMapper(loader);
            diagnostics.mapperTable(mapperRegistration.owner().getClass(), mapperRegistration.field().getName(),
                    mapperRegistration.installed().size());
            HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.AVAILABLE,
                    "CoverImageLoader AudioCover Mapper，等待首次映射");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            diagnostics.failure(REGISTER_ERROR, e);
            HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.DEGRADED,
                    "封面映射失败，保留宿主加载流程：" + CoverDiagnostics.errorType(e));
        }
    }

    void unhook() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            try {
                detach();
            } catch (ReflectiveOperationException | RuntimeException e) {
                Log.w(TAG, "还原行封面映射失败：" + HostDb.brief(e));
            } finally {
                mapperRegistration = null;
                fetcherRegistration = null;
                currentLoader = null;
                coverBytes = null;
            }
        }
        if (handle != null) handle.unhook();
    }

    private void detach() throws IllegalAccessException {
        if (fetcherRegistration != null) fetcherRegistration.remove();
        if (mapperRegistration != null) mapperRegistration.remove();
        fetcherRegistration = null;
        mapperRegistration = null;
        lastMappingSucceeded = null;
        mapperSeen = factorySeen = false;
        currentLoader = null;
    }

    private FetcherRegistration registerFetcher(Object loader) throws ReflectiveOperationException {
        var coverClass = Reflection.getOrCreateKotlinClass(coverType);
        for (Method getter : loader.getClass().getMethods()) {
            Class<?> type = getter.getReturnType();
            if (Modifier.isStatic(getter.getModifiers()) || getter.getParameterCount() != 0
                    || !type.getPackageName().equals(loader.getClass().getPackageName())) continue;
            Object registry = null;
            for (Method accessor : type.getMethods()) {
                if (Modifier.isStatic(accessor.getModifiers()) || accessor.getParameterCount() != 0
                        || accessor.getReturnType() != List.class
                        || !accessor.getGenericReturnType().getTypeName()
                        .contains("coil3.fetch.Fetcher$Factory")) continue;
                if (registry == null) registry = getter.invoke(loader);
                if (registry == null) break;
                @SuppressWarnings("unchecked")
                List<Object> entries = (List<Object>) accessor.invoke(registry);
                FetcherRegistration registration = replaceFetcher(entries, coverClass, loader);
                if (registration != null) return registration;
            }
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType() != List.class) continue;
                if (registry == null) registry = getter.invoke(loader);
                if (registry == null) break;
                if (!field.trySetAccessible() || !(field.get(registry) instanceof List<?> raw)) continue;
                String registryType = field.getGenericType().getTypeName();
                for (Object entry : raw) {
                    if (entry instanceof Function0<?> supplier) {
                        Object resolved = supplier.invoke();
                        if (resolved instanceof List<?> nested) {
                            @SuppressWarnings("unchecked")
                            List<Object> entries = (List<Object>) nested;
                            FetcherRegistration registration = replaceFetcher(entries, coverClass, loader);
                            if (registration != null) return registration;
                        }
                    } else if (registryType.contains("coil3.fetch.Fetcher$Factory")) {
                        @SuppressWarnings("unchecked")
                        List<Object> entries = (List<Object>) raw;
                        FetcherRegistration registration = replaceFetcher(entries, coverClass, loader);
                        if (registration != null) return registration;
                    }
                }
            }
        }
        return null;
    }

    private FetcherRegistration replaceFetcher(List<Object> entries, kotlin.reflect.KClass<?> coverClass,
                                               Object loader) throws ReflectiveOperationException {
        for (int index = 0; index < entries.size(); index++) {
            if (!(entries.get(index) instanceof Pair<?, ?> pair) || !coverClass.equals(pair.getSecond())) continue;
            Object original = pair.getFirst();
            Method create = findFactoryCreate(original);
            if (create == null) continue;
            Object factory = createFetcherFactory(original, create, loader);
            Pair<?, ?> replacement = new Pair<>(factory, coverClass);
            entries.set(index, replacement);
            return new FetcherRegistration(entries, index, pair, replacement);
        }
        return null;
    }
    private Method findFactoryCreate(Object factory) {
        if (factory == null) return null;
        for (Class<?> api : factory.getClass().getInterfaces()) {
            for (Method method : api.getMethods()) {
                Class<?>[] types = method.getParameterTypes();
                if (!method.getName().equals("create") || types.length != 3 || types[0] != Object.class) continue;
                return method;
            }
        }
        return null;
    }

    private Object createFetcherFactory(Object original, Method create, Object loader) {
        Class<?> api = create.getDeclaringClass();
        return Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[] {api}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> "SpwLxAudioCoverFetcherFactory";
                };
            }
            if (closed || !method.getName().equals(create.getName()) || method.getParameterCount() != 3) return null;
            Object[] safeArgs = args == null ? new Object[0] : args;
            if (safeArgs.length == 3 && coverType.isInstance(safeArgs[0])) {
                Object fetcher = byteFetcher(safeArgs[0], safeArgs[1], loader, coverBytes);
                if (fetcher != null) return fetcher;
            }
            try {
                return create.invoke(original, safeArgs);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    Object byteFetcher(Object model, Object options, Object loader, Function<String, byte[]> provider)
            throws ReflectiveOperationException {
        if (closed) return null;
        diagnostics.row(FETCH, model, loader);
        if (model == null || loader == null) {
            diagnostics.count(BAD_ARGS);
            return null;
        }
        Object shared = currentLoader;
        if (shared != null && shared != loader) diagnostics.count(OTHER_LOADER);
        StreamServer server = StreamServer.get();
        if (server == null) {
            diagnostics.count(OFFLINE);
            return null;
        }
        String id = trackIdForCover(model, server.baseUrl(), diagnostics);
        if (id == null) {
            observeRequest(true);
            return null;
        }
        diagnostics.count(FETCH_LX);
        if (java.awt.EventQueue.isDispatchThread()) {
            diagnostics.count(ON_UI);
            return null;
        }
        Object factory = findFetcherFactory(loader, Reflection.getOrCreateKotlinClass(byte[].class));
        if (factory == null) {
            diagnostics.count(NO_FACTORY);
            reportFallback("未找到 Coil 字节取图器");
            return null;
        }
        for (Class<?> api : factory.getClass().getInterfaces()) {
            for (Method create : api.getMethods()) {
                Class<?>[] types = create.getParameterTypes();
                if (!create.getName().equals("create") || types.length != 3 || types[0] != Object.class
                        || !types[1].isInstance(options) || !types[2].isInstance(loader)) continue;
                byte[] bytes = provider.apply(id);
                if (closed) return null;
                if (bytes == null || bytes.length == 0) {
                    diagnostics.count(EMPTY);
                    return null;
                }
                Object fetcher = create.invoke(factory, bytes, options, loader);
                diagnostics.count(fetcher == null ? NO_FETCHER : CREATED);
                if (fetcher != null) {
                    diagnostics.count(SUBMITTED);
                    reportBytes();
                }
                return fetcher;
            }
        }
        diagnostics.count(NO_METHOD);
        return null;
    }

    private static Object findFetcherFactory(Object loader, kotlin.reflect.KClass<?> modelType)
            throws ReflectiveOperationException {
        for (Method getter : loader.getClass().getMethods()) {
            Class<?> type = getter.getReturnType();
            if (Modifier.isStatic(getter.getModifiers()) || getter.getParameterCount() != 0
                    || !type.getPackageName().equals(loader.getClass().getPackageName())) continue;
            Object registry = null;
            for (Method accessor : type.getMethods()) {
                if (Modifier.isStatic(accessor.getModifiers()) || accessor.getParameterCount() != 0
                        || accessor.getReturnType() != List.class
                        || !accessor.getGenericReturnType().getTypeName()
                        .contains("coil3.fetch.Fetcher$Factory")) continue;
                if (registry == null) registry = getter.invoke(loader);
                if (registry == null) break;
                if (accessor.invoke(registry) instanceof List<?> entries) {
                    Object factory = findFetcherFactory(entries, modelType, false);
                    if (factory != null) return factory;
                }
            }
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType() != List.class) continue;
                if (registry == null) registry = getter.invoke(loader);
                if (registry == null) break;
                if (!field.trySetAccessible() || !(field.get(registry) instanceof List<?> entries)) continue;
                String registryType = field.getGenericType().getTypeName();
                boolean lazyFetchers = registryType.contains("kotlin.jvm.functions.Function0")
                        && !registryType.contains("coil3.decode.Decoder");
                Object factory = findFetcherFactory(entries, modelType, lazyFetchers);
                if (factory != null) return factory;
            }
        }
        return null;
    }

    private static Object findFetcherFactory(List<?> entries, kotlin.reflect.KClass<?> modelType,
                                             boolean lazyFetchers) throws ReflectiveOperationException {
        for (Object entry : entries) {
            if (entry instanceof Pair<?, ?> pair && modelType.equals(pair.getSecond())) return pair.getFirst();
            if (entry instanceof List<?> nested) {
                Object factory = findFetcherFactory(nested, modelType, false);
                if (factory != null) return factory;
            }
            if (lazyFetchers && entry instanceof Function0<?> supplier) {
                Object resolved = supplier.invoke();
                if (resolved instanceof List<?> nested) {
                    Object factory = findFetcherFactory(nested, modelType, false);
                    if (factory != null) return factory;
                }
            }
        }
        return null;
    }

    private synchronized void observeRequest(boolean factory) {
        if (closed || lastMappingSucceeded != null || (factory ? factorySeen : mapperSeen)) return;
        if (factory) factorySeen = true;
        else mapperSeen = true;
        HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.AVAILABLE,
                "收到列表请求，尚未识别 LX 曲目，Mapper=" + mapperSeen + "，取图工厂=" + factorySeen);
    }

    private synchronized void reportFallback(String reason) {
        if (closed || lastMappingSucceeded != null) return;
        lastMappingSucceeded = false;
        HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.DEGRADED, reason);
    }

    private synchronized void reportBytes() {
        if (closed || Boolean.TRUE.equals(lastMappingSucceeded)) return;
        lastMappingSucceeded = true;
        HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.AVAILABLE,
                "已向 Coil 提交 LX 封面字节");
        Log.i(TAG, "1.21 行封面字节已提交");
    }

    private MapperRegistration registerMapper(Object loader) throws ReflectiveOperationException {
        for (Method getter : loader.getClass().getMethods()) {
            Class<?> type = getter.getReturnType();
            if (Modifier.isStatic(getter.getModifiers()) || getter.getParameterCount() != 0
                    || !type.getPackageName().equals(loader.getClass().getPackageName())) continue;
            Object registry = null;
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType() != List.class) continue;
                if (registry == null) registry = getter.invoke(loader);
                if (registry == null) break;
                if (!field.trySetAccessible() || !(field.get(registry) instanceof List<?> entries)) continue;
                for (Object entry : entries) {
                    if (!(entry instanceof Pair<?, ?> pair)
                            || !Reflection.getOrCreateKotlinClass(String.class).equals(pair.getSecond())) continue;
                    Method map = findMapperMethod(pair.getFirst());
                    if (map == null) continue;
                    Object mapper = createMapper(pair.getFirst(), map);
                    var extra = new Pair<>(mapper, Reflection.getOrCreateKotlinClass(coverType));
                    var copy = new ArrayList<Object>(entries.size() + 1);
                    copy.add(extra);
                    copy.addAll(entries);
                    List<?> replacement = List.copyOf(copy);
                    field.set(registry, replacement);
                    return new MapperRegistration(registry, field, entries, replacement, extra);
                }
            }
        }
        throw new NoSuchFieldException("Coil String → Uri mapper");
    }

    private Method findMapperMethod(Object mapper) {
        if (mapper == null) return null;
        for (Class<?> api : mapper.getClass().getInterfaces()) {
            for (Method method : api.getDeclaredMethods()) {
                if (Modifier.isAbstract(method.getModifiers()) && method.getReturnType() == uriType
                        && method.getParameterCount() == 1 && method.getParameterTypes()[0] == Object.class) {
                    return method;
                }
            }
        }
        return null;
    }

    private Object createMapper(Object stringMapper, Method map) {
        Class<?> api = map.getDeclaringClass();
        return Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[] {api}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> "SpwLxAudioCoverUrlMapper";
                };
            }
            MapperRegistration active = mapperRegistration;
            if (closed || active == null || active.entry().getFirst() != proxy || !method.equals(map)) return null;
            diagnostics.row(MAP, args[0], null);
            if (!coverType.isInstance(args[0])) {
                diagnostics.count(WRONG_MODEL);
                return null;
            }
            StreamServer server = StreamServer.get();
            if (server == null) {
                diagnostics.count(OFFLINE);
                return null;
            }
            try {
                String id = trackIdForCover(args[0], server.baseUrl(), diagnostics);
                if (id == null) {
                    observeRequest(false);
                    return null;
                }
                diagnostics.count(MAP_LX);
                Object uri = map.invoke(stringMapper, server.coverUrl(id));
                diagnostics.count(uri != null ? MAPPED : MAP_ERROR);
                reportMapping(active, uri != null);
                return uri;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                diagnostics.failure(MAP_ERROR, e);
                reportMapping(active, false);
                return null;
            }
        });
    }

    private synchronized void reportMapping(MapperRegistration active, boolean success) {
        if (active != mapperRegistration || Boolean.valueOf(success).equals(lastMappingSucceeded)) return;
        lastMappingSucceeded = success;
        if (success) {
            HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.AVAILABLE,
                    "CoverImageLoader AudioCover Mapper，已映射 LX 封面地址");
            Log.i(TAG, "1.21 行封面地址已映射");
        } else {
            HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.DEGRADED,
                    "宿主封面地址转换失败，保留宿主加载流程");
        }
    }

    static String trackIdForCover(Object cover, String baseUrl) {
        return trackIdForCover(cover, baseUrl, null);
    }

    private static String trackIdForCover(Object cover, String baseUrl, CoverDiagnostics diagnostics) {
        if (cover == null || baseUrl == null) return null;
        try {
            String path = HostCoverHook.pathOf(cover);
            if (diagnostics != null) diagnostics.count(path == null ? TEXT : VRI);
            if (path == null) {
                String text = cover.toString();
                if (text.startsWith("AudioCover(vri=")) {
                    text = text.substring("AudioCover(vri=".length()).split("[,)]", 2)[0];
                }
                path = text;
            }
            if (path.startsWith("Vri(")) {
                path = path.substring(4).replaceFirst("\\)$", "").replaceFirst("^(value|path|raw)=", "");
            }
            String id = HostCoverHook.oursSongId(path, baseUrl);
            if (diagnostics != null) diagnostics.path(path, baseUrl, id != null);
            return id;
        } catch (Exception error) {
            if (diagnostics != null) diagnostics.failure(PATH_ERROR, error);
            return null;
        }
    }

    private record MapperRegistration(Object owner, Field field, List<?> original, List<?> installed,
                                      Pair<?, ?> entry) {
        void remove() throws IllegalAccessException {
            Object current = field.get(owner);
            if (current == installed) {
                field.set(owner, original);
            } else if (current instanceof List<?> entries) {
                var remaining = new ArrayList<>(entries);
                if (remaining.removeIf(item -> item == entry)) field.set(owner, List.copyOf(remaining));
            }
        }
    }

    private record FetcherRegistration(List<Object> entries, int index, Pair<?, ?> original, Pair<?, ?> entry) {
        void remove() {
            if (index >= 0 && index < entries.size() && entries.get(index) == entry) {
                entries.set(index, original);
            } else if (entries.remove(entry)) {
                entries.add(Math.min(index, entries.size()), original);
            }
        }
    }
}