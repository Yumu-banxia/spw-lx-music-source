package com.lxs4spw.lx.host;

import com.lxs4spw.lx.core.PluginPaths;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.library.TrackStore;
import com.lxs4spw.lx.stream.StreamServer;
import kotlin.Pair;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.internal.Reflection;
import kotlin.reflect.KClass;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HostCoverImageLoaderHookTest {
    private static final String BASE = "http://127.0.0.1:45331";
    private HostCoverImageLoaderHook hook;

    @BeforeEach
    void start() {
        HostCompatibility.start("1.21.0", "0.6.4");
        hook = new HostCoverImageLoaderHook(Cover.class, URI.class);
    }

    @AfterEach
    void close() {
        hook.unhook();
    }

    @Test
    void extractsTrackIdFromAudioCoverPath() {
        assertEquals("abc123", id("AudioCover(vri=Vri(" + BASE + "/lx/abc123?q=auto))"));
        assertEquals("abc123", id("AudioCover(vri=Vri(" + BASE + "/lx/abc123), size=0)"));
        assertEquals("abc123", id(BASE + "/cover/abc123"));
        assertEquals("abc123", id("lx:abc123"));
        assertEquals("abc123", HostCoverImageLoaderHook.trackIdForCover(
                new VriCover(new Vri(BASE + "/lx/abc123?q=auto")), BASE));
    }

    @Test
    void ignoresForeignAudioCoverPaths() {
        assertNull(id("AudioCover(vri=Vri(file:///music/local.flac))"));
        assertNull(id("https://example.org/lx/abc123"));
        assertNull(id("http://127.0.0.1:45332/lx/abc123"));
        assertNull(id("file:///music/lx/abc123"));
        assertNull(id(BASE + "/lx/abc123/more"));
        assertNull(id(BASE + "/lx/abc%2F123"));
        assertNull(id(BASE + "/lx/?q=auto"));
        assertNull(HostCoverImageLoaderHook.trackIdForCover(null, BASE));
    }

    @Test
    void replacesReadOnlyMapperListOnceAndRestoresItWhenLoaderChangesOrStops() {
        var first = new Loader();
        var second = new Loader();
        var original = first.registry.mappers;
        var secondOriginal = second.registry.mappers;
        hook.onLoader(first);
        var installed = first.registry.mappers;
        assertEquals(2, installed.size());
        assertSame(original.getFirst(), installed.getLast());
        assertEquals(Reflection.getOrCreateKotlinClass(Cover.class), installed.getFirst().getSecond());
        assertEquals(1, first.registry.keys.size());
        assertFalse(first.unrelatedGetterCalled);
        hook.onLoader(first);
        assertSame(installed, first.registry.mappers);
        hook.onLoader(second);
        assertSame(original, first.registry.mappers);
        assertEquals(2, second.registry.mappers.size());
        hook.unhook();
        hook.onLoader(first);
        assertSame(original, first.registry.mappers);
        assertSame(secondOriginal, second.registry.mappers);
    }

    @Test
    void keepsAudioCoverModelWhenNativeFactoryIsAvailable() throws Exception {
        var direct = new HostCoverImageLoaderHook(Cover.class, URI.class, true);
        var loader = new Loader();
        var original = loader.registry.mappers;
        loader.registry.fetchers = List.of(() -> new ArrayList<>(List.of(
                new Pair<>((value, options, owner) -> value,
                        Reflection.getOrCreateKotlinClass(byte[].class)),
                new Pair<>((value, options, owner) -> "foreign:" + value,
                        Reflection.getOrCreateKotlinClass(Cover.class)))));
        var originalCoverFactory = loader.registry.fetcherEntries().stream()
                .filter(entry -> entry.getSecond().equals(Reflection.getOrCreateKotlinClass(Cover.class)))
                .findFirst().orElseThrow();
        try {
            direct.onLoader(loader);
            assertSame(original, loader.registry.mappers);
            assertTrue(HostCompatibility.reportText().contains("AudioCover 工厂已替换，等待字节交付"));
            assertTrue(StreamServer.start() > 0);
            byte[] data = {4, 5, 6};
            var mapped = new VriCover(new Vri("Vri(value=" + StreamServer.get().url("abc123", "auto") + ")"));
            assertSame(data, direct.byteFetcher(mapped, new Object(), loader, id -> {
                assertEquals("abc123", id);
                return data;
            }));
            direct.unhook();
            assertEquals(originalCoverFactory, loader.registry.fetcherEntries().stream()
                    .filter(entry -> entry.getSecond().equals(Reflection.getOrCreateKotlinClass(Cover.class)))
                    .findFirst().orElseThrow());
        } finally {
            StreamServer.stop();
            direct.unhook();
        }
    }

    @Test
    void usesMapperWhenOnlyByteArrayFetcherIsRegistered() {
        var direct = new HostCoverImageLoaderHook(Cover.class, URI.class, true);
        var loader = new Loader();
        loader.registry.fetchers = List.of(() -> List.of(new Pair<>((value, options, owner) -> value,
                Reflection.getOrCreateKotlinClass(byte[].class))));
        try {
            direct.onLoader(loader);
            assertEquals(2, loader.registry.mappers.size());
            assertTrue(HostCompatibility.reportText().contains("CoverImageLoader AudioCover Mapper"));
        } finally {
            direct.unhook();
        }
    }
    @Test
    void uninstallPreservesAnotherPluginsRegistration() {
        var loader = new Loader();
        var original = loader.registry.mappers.getFirst();
        hook.onLoader(loader);
        var extra = new Pair<Mapper, KClass<?>>(
                value -> null, Reflection.getOrCreateKotlinClass(Integer.class));
        var updated = new ArrayList<>(loader.registry.mappers);
        updated.addFirst(extra);
        loader.registry.mappers = List.copyOf(updated);
        hook.unhook();
        assertEquals(List.of(extra, original), loader.registry.mappers);
    }

    @Test
    void reportsActualMapperAvailabilityAndRecoversWithNewLoader() {
        hook.onLoader(null);
        assertEquals(HostCompatibility.CapabilityStatus.DEGRADED, status());
        var unsupported = new Loader();
        unsupported.registry.mappers = List.of();
        hook.onLoader(unsupported);
        assertEquals(HostCompatibility.CapabilityStatus.DEGRADED, status());
        assertEquals(1, unsupported.registry.keys.size());
        assertTrue(unsupported.registry.mappers.isEmpty());
        hook.onLoader(new Loader());
        assertEquals(HostCompatibility.CapabilityStatus.AVAILABLE, status());
        assertTrue(HostCompatibility.reportText().contains("实例=2"));
        assertTrue(HostCompatibility.reportText().contains("NoSuchFieldException"));
    }

    @Test
    void handlesMapperFailureAndIgnoresStaleSnapshotAfterUninstall() {
        var loader = new Loader();
        Mapper stringMapper = value -> {
            if (value.toString().endsWith("/bad")) throw new IllegalArgumentException("private data");
            return URI.create((String) value);
        };
        loader.registry.mappers = List.of(new Pair<>(stringMapper, Reflection.getOrCreateKotlinClass(String.class)));
        hook.onLoader(loader);
        Mapper mapper = loader.registry.mappers.getFirst().getFirst();
        assertTrue(HostCompatibility.reportText().contains("等待首次映射"));
        try {
            assertTrue(StreamServer.start() > 0);
            assertNull(mapper.a(new Cover("lx:bad")));
            assertEquals(HostCompatibility.CapabilityStatus.DEGRADED, status());
            assertNotNull(mapper.a(new Cover("lx:abc123")));
            assertEquals(HostCompatibility.CapabilityStatus.AVAILABLE, status());
            assertTrue(HostCompatibility.reportText().contains("已映射 LX 封面地址"));
            hook.unhook();
            assertNull(mapper.a(new Cover("lx:abc123")));
            String report = HostCompatibility.reportText();
            assertTrue(report.contains("Mapper：回调=2，LX=2，映射成功=1，转换失败=1"));
            assertTrue(report.contains("IllegalArgumentException"));
            assertFalse(report.contains("private data"));
            assertFalse(report.contains("abc123"));
            HostCompatibility.start("1.21.0", "0.6.4");
            assertTrue(HostCompatibility.reportText().contains("Mapper：回调=0"));
            assertFalse(HostCompatibility.reportText().contains("IllegalArgumentException"));
        } finally {
            StreamServer.stop();
        }
    }

    @Test
    void nativeFactoryBypassesMapperOnlyForMappedCovers() throws Exception {
        var loader = new Loader();
        var options = new Object();
        byte[] data = {1, 2, 3};
        loader.registry.fetchers = List.of(() -> List.of(new Pair<>((value, opts, owner) -> {
            assertSame(options, opts);
            assertSame(loader, owner);
            return value;
        }, Reflection.getOrCreateKotlinClass(byte[].class))));
        try {
            assertTrue(StreamServer.start() > 0);
            var mapped = new VriCover(new Vri("Vri(value=" + StreamServer.get().url("abc123", "auto") + ")"));
            assertSame(data, hook.byteFetcher(mapped, options, loader, id -> {
                assertEquals("abc123", id);
                return data;
            }));
            assertNull(hook.byteFetcher(mapped, options, loader, id -> new byte[0]));
            assertNull(hook.byteFetcher(new Cover("file:///music/local.flac"), options, loader, id -> fail()));
            assertNull(hook.byteFetcher(new Cover("https://example.org/lx/abc123"), options, loader, id -> fail()));
            hook.unhook();
            assertNull(hook.byteFetcher(mapped, options, loader, id -> fail()));
            String report = HostCompatibility.reportText();
            assertTrue(report.contains("取图工厂：回调=4，LX=2，创建成功=1，已提交=1，空图=1"), report);
            assertTrue(report.contains("模型=" + Cover.class.getName()));
            assertTrue(report.contains("外部地址=1"));
            assertFalse(report.contains("example.org"));
            assertFalse(report.contains("local.flac"));
        } finally {
            StreamServer.stop();
        }
    }

    @Test
    void separatesFactoryFallbacksAndUnmatchedModelsWithoutLeakingTheirContent() throws Exception {
        var loader = new Loader();
        hook.onLoader(loader);
        assertTrue(HostCompatibility.reportText().contains("尚未收到行请求"));
        try {
            assertTrue(StreamServer.start() > 0);
            var otherLoader = new Loader();
            var model = new Cover("lx:private_track");
            var options = new Object();
            assertNull(hook.byteFetcher(new Cover("http://127.0.0.1:0/lx/private_track"), options, otherLoader, id -> fail()));
            assertNull(hook.byteFetcher(new Cover("lx-missing"), options, loader, id -> fail()));
            assertTrue(HostCompatibility.reportText().contains("已收到请求，尚未识别 LX"));
            assertNull(hook.byteFetcher(model, options, loader, id -> fail()));
            java.awt.EventQueue.invokeAndWait(() -> {
                try {
                    assertNull(hook.byteFetcher(model, options, loader, id -> fail()));
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            });
            String text = HostCompatibility.reportText();
            assertTrue(text.contains("非共享实例=1"));
            assertTrue(text.contains("其他回环=1"));
            assertTrue(text.contains("ID 无效或未登记=1"));
            assertTrue(text.contains("界面线程跳过=1，缺字节工厂=1"));
            assertTrue(text.contains("已识别 LX，尚未映射地址或交付图片"));
            assertFalse(text.contains("private_track"));
        } finally {
            StreamServer.stop();
        }
    }

    @Test
    void mapsOnlyPluginCoversAndServesCachedImageThroughLoopback(@TempDir Path temp) throws Exception {
        var loader = new Loader();
        hook.onLoader(loader);
        Mapper mapper = loader.registry.mappers.getFirst().getFirst();
        assertNull(mapper.a(new Cover("lx:abc123")));
        PluginPaths.setDataDir(temp);
        TrackStore.init(temp);
        try {
            assertTrue(StreamServer.start() > 0);
            StreamServer server = StreamServer.get();
            TrackStore.putAll(List.of(new TrackRecord("abc123", "local", "Title", "Artist",
                    "Album", 1000, "https://example.invalid/cover.png", null,
                    temp.resolve("song.flac").toString(), "")));
            byte[] image = Base64.getDecoder().decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
            Files.write(Files.createDirectories(temp.resolve("covers")).resolve("abc123.img"), image);
            assertNull(mapper.a(server.url("abc123", "auto")));
            assertNull(mapper.a(new Cover("file:///not-ours.flac")));
            assertNull(mapper.a(new Cover("https://example.org/lx/abc123")));
            URI uri = mapper.a(new Cover("AudioCover(vri=Vri(" + server.url("abc123", "auto") + "))"));
            assertEquals(URI.create(server.coverUrl("abc123")), uri);
            assertEquals(uri, mapper.a(new Cover(temp.resolve("song.flac").toString())));
            assertTrue(HostCompatibility.reportText().contains("已映射地址，尚未收到回环封面 GET"));
            var request = (HttpURLConnection) uri.toURL().openConnection();
            request.setConnectTimeout(3000);
            request.setReadTimeout(3000);
            try (var input = request.getInputStream()) {
                assertEquals(200, request.getResponseCode());
                assertEquals("image/png", request.getContentType());
                assertArrayEquals(image, input.readAllBytes());
            } finally {
                request.disconnect();
            }
            var missing = (HttpURLConnection) URI.create(server.coverUrl("missing")).toURL().openConnection();
            try {
                missing.setRequestMethod("HEAD");
                assertEquals(404, missing.getResponseCode());
            } finally {
                missing.disconnect();
            }
            String report = HostCompatibility.reportText();
            assertTrue(report.contains("回环 /cover/：GET=1，HEAD=1，200=1，404=1"));
            assertTrue(report.contains("封面服务：请求=1，缓存命中=1"));
            assertTrue(report.contains("模型不符=1"));
            assertTrue(report.contains("服务未启动=1"));
            assertFalse(report.contains("abc123"));
            assertFalse(report.contains("song.flac"));
        } finally {
            StreamServer.stop();
            TrackStore.clear();
            PluginPaths.setDataDir(null);
        }
    }

    private static String id(String text) {
        return HostCoverImageLoaderHook.trackIdForCover(new Cover(text), BASE);
    }

    private static HostCompatibility.CapabilityStatus status() {
        return HostCompatibility.snapshot().stream().filter(c -> c.id().equals("cover-row"))
                .findFirst().orElseThrow().status();
    }

    private record Cover(String text) {
        @Override
        public String toString() { return text; }
    }

    record VriCover(Vri value) {
        public Vri getVri() { return value; }
    }

    record Vri(String path) {}

    // 复现 SPW 1.21 的混淆签名及 Kotlin Pair<Mapper, KClass> 表。
    interface Mapper { URI a(Object value); }
    interface Keyer { String a(Object value); }
    interface Factory { Object create(Object value, Object options, Loader loader); }

    static final class Registry {
        private List<Function0<List<Pair<Factory, KClass<?>>>>> fetchers = List.of();

        List<Pair<Factory, KClass<?>>> fetcherEntries() {
            return fetchers.stream().flatMap(factory -> factory.invoke().stream()).toList();
        }
        private final List<Pair<Keyer, KClass<?>>> keys = List.of(
                new Pair<>(Object::toString, Reflection.getOrCreateKotlinClass(String.class)));
        private List<Pair<Mapper, KClass<?>>> mappers = List.of(
                new Pair<>(value -> URI.create((String) value), Reflection.getOrCreateKotlinClass(String.class)));
    }

    static final class Loader {
        final Registry registry = new Registry();
        boolean unrelatedGetterCalled;

        public Registry b() { return registry; }
        public String c() {
            unrelatedGetterCalled = true;
            return "unrelated";
        }
    }
}
