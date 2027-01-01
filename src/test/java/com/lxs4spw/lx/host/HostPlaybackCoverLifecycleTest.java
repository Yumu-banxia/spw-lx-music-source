package com.lxs4spw.lx.host;

import com.lxs4spw.lx.core.Log;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** 用可暂停的宿主方法复现切歌，执行真实的封面队列、反射绑定和日志路径。 */
@Isolated
class HostPlaybackCoverLifecycleTest {
    private final Host host = new Host();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Path previousLog = Log.file();

    @BeforeEach
    void start(@TempDir Path directory) throws Exception {
        Log.init(directory);
        HostCompatibility.start("1.21.0", "0.6.4");
        var binding = field("binding");
        var constructor = binding.getType().getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        binding.set(null, constructor.newInstance(
                Bitmap.class.getConstructor(Host.class), Bitmap.class.getMethod("close"),
                Host.class.getMethod("decode", byte[].class, int.class, int.class, boolean.class), host,
                Host.class.getMethod("wrap", Host.class), host,
                Host.class.getMethod("updateImageBitmap", Host.class, Bitmap.class, String.class),
                host, Host.class.getMethod("cacheChanged", Bitmap.class),
                Host.class.getMethod("mediaItem"), Host.class.getMethod("value"), List.of(Host.class.getMethod("id"))));
        field("coverBytes").set(null, (Function<String, byte[]>) id -> new byte[]{1});
        field("coverWorker").set(null, worker);
    }

    @AfterEach
    void stop() throws Exception {
        host.resume.countDown();
        HostPlaybackCoverHook.uninstall();
        worker.shutdownNow();
        assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
        Log.init(previousLog == null ? null : previousLog.getParent().getParent());
    }

    @Test
    void switchDuringDecodeClosesDiscardedBitmapWithoutReportingSuccess() throws Exception {
        host.pauseDecode = true;
        play("a");
        switchWhilePaused();
        assertTrue(HostCompatibility.reportText().contains("播放器位图：排队=1，写入=0，复用=0，取消=1"));
        assertAll(
                () -> assertEquals(1, host.bitmaps.getFirst().closes),
                () -> assertEquals(0, host.cacheCalls),
                () -> assertEquals(List.of(), host.updated),
                () -> assertEquals(0, successes()));
    }

    @Test
    void switchDuringCacheNotificationCancelsThePendingHostWrite() throws Exception {
        host.pauseCache = true;
        play("a");
        switchWhilePaused();
        assertAll(
                () -> assertEquals(0, host.closedWhileInUse),
                () -> assertEquals(1, host.bitmaps.getFirst().closes),
                () -> assertEquals(List.of(), host.updated),
                () -> assertEquals(0, successes()));
    }

    @Test
    void switchDuringReuseDoesNotCloseBitmapWhileCacheIsUsingIt() throws Exception {
        play("a");
        drain();
        host.pauseCache = true;
        play("a");
        switchWhilePaused();
        assertEquals(0, host.closedWhileInUse);
        assertEquals(1, host.bitmaps.size());
        assertEquals(1, host.bitmaps.getFirst().closes);
        assertEquals(List.of("lx:a"), host.updated);
        assertEquals(1, successes());
    }

    @Test
    void newerPluginTrackSupersedesPendingWriteAndSurvivesUntilUninstall() throws Exception {
        host.pauseCache = true;
        play("a");
        assertTrue(host.paused.await(5, TimeUnit.SECONDS));
        play("b");
        host.resume.countDown();
        drain();
        assertEquals(List.of("lx:b"), host.updated);
        assertEquals(1, host.bitmaps.getFirst().closes);
        assertEquals(0, host.bitmaps.getLast().closes);
        assertEquals(1, successes());
        HostPlaybackCoverHook.uninstall();
        assertEquals(1, host.bitmaps.getLast().closes);
    }

    @Test
    void failedReplacementRetainsPreviousBitmapForReuse() throws Exception {
        play("a");
        drain();
        host.failUpdate = true;
        play("b");
        drain();
        host.failUpdate = false;
        play("a");
        drain();
        assertEquals(2, host.bitmaps.size());
        assertEquals(List.of("lx:a", "lx:a"), host.updated);
        assertEquals(1, successes());
        assertTrue(HostCompatibility.reportText().contains("播放器位图：排队=3，写入=2，复用=1，取消=0"));
        assertTrue(HostCompatibility.reportText().contains("写入失败=1"));
        HostPlaybackCoverHook.uninstall();
        for (Bitmap bitmap : host.bitmaps) assertEquals(1, bitmap.closes);
    }

    @Test
    void uninstallDuringCacheNotificationReleasesBitmapWithoutWritingOrWarning() throws Exception {
        host.pauseCache = true;
        play("a");
        assertTrue(host.paused.await(5, TimeUnit.SECONDS));
        HostPlaybackCoverHook.uninstall();
        host.resume.countDown();
        assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
        assertEquals(1, host.bitmaps.getFirst().closes);
        assertEquals(List.of(), host.updated);
        assertEquals(0, successes());
        assertFalse(Files.exists(Log.file()) && Files.readString(Log.file()).contains("播放器封面补写失败"));
    }

    @Test
    void delayedMediaPollDoesNotReplaceNewerHookRequest() throws Exception {
        var poll = HostPlaybackCoverHook.class.getDeclaredMethod("pollMediaItem");
        poll.setAccessible(true);
        var task = new FutureTask<>(() -> poll.invoke(null));
        Thread.startVirtualThread(task);
        try {
            assertTrue(host.paused.await(5, TimeUnit.SECONDS));
            play("b");
            drain();
        } finally {
            host.resume.countDown();
            task.get(5, TimeUnit.SECONDS);
        }
        drain();
        assertEquals(List.of("lx:b"), host.updated);
        assertEquals(1, successes());

        // 相同的宿主读数在没有并发切歌时应当生效，并释放上一张封面。
        poll.invoke(null);
        drain();
        assertEquals(List.of("lx:b", "lx:a"), host.updated);
        assertEquals(1, host.bitmaps.getFirst().closes);
        assertEquals(0, host.bitmaps.getLast().closes);
        assertEquals(2, successes());
    }

    private static Field field(String name) throws Exception {
        var field = HostPlaybackCoverHook.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private void play(String id) throws Exception {
        var method = HostPlaybackCoverHook.class.getDeclaredMethod("scheduleCover", String.class, String.class);
        method.setAccessible(true);
        method.invoke(null, "lx:" + id, id);
    }

    private void switchWhilePaused() throws Exception {
        assertTrue(host.paused.await(5, TimeUnit.SECONDS));
        var clear = HostPlaybackCoverHook.class.getDeclaredMethod("clearActive");
        clear.setAccessible(true);
        clear.invoke(null);
        host.resume.countDown();
        drain();
    }

    private void drain() throws Exception {
        worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
    }

    private long successes() throws Exception {
        if (!Files.exists(Log.file())) return 0;
        return Files.readAllLines(Log.file()).stream().filter(s -> s.contains("播放器封面已接管")).count();
    }

    static final class Bitmap {
        int closes;
        public Bitmap(Host host) { host.bitmaps.add(this); }
        public void close() { closes++; }
    }

    static final class Host {
        final CountDownLatch paused = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        final List<Bitmap> bitmaps = new ArrayList<>();
        final List<String> updated = new ArrayList<>();
        boolean pauseDecode, pauseCache, failUpdate;
        int cacheCalls, closedWhileInUse;

        public Host mediaItem() { return this; }
        public Host value() { return this; }
        public String id() throws InterruptedException {
            pause();
            return "lx:a";
        }

        public Host decode(byte[] bytes, int width, int height, boolean flag) throws InterruptedException {
            if (pauseDecode) pause();
            return this;
        }

        public static Host wrap(Host image) { return image; }

        public void cacheChanged(Bitmap bitmap) throws InterruptedException {
            cacheCalls++;
            if (pauseCache) pause();
            if (bitmap.closes != 0) closedWhileInUse++;
        }

        public static void updateImageBitmap(Host host, Bitmap bitmap, String mediaId) {
            if (bitmap.closes != 0) host.closedWhileInUse++;
            if (host.failUpdate) throw new IllegalStateException("simulated update failure");
            host.updated.add(mediaId);
        }

        private void pause() throws InterruptedException {
            paused.countDown();
            if (!resume.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timed out");
        }
    }
}
