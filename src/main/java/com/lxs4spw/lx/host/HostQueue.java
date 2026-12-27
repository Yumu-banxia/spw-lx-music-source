package com.lxs4spw.lx.host;

import com.lxs4spw.lx.core.ConfigStore;
import com.lxs4spw.lx.core.HostWorker;
import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.stream.StreamServer;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** 通过宿主 PlaybackController 提交原生播放队列。 */
public final class HostQueue {
    private static final String TAG = "queue";
    private static final String CLS_CONTROLLER = "com.xuncorp.voxzen.service.PlaybackController";
    private static final String CLS_MEDIA = "com.xuncorp.pisces.PiscesMediaItem";

    private HostQueue() {}

    public static void replaceQueue(List<TrackRecord> tracks, int startIndex) throws Exception {
        if (tracks == null || tracks.isEmpty()) throw new IllegalArgumentException("播放列表为空");
        int start = Math.max(0, Math.min(startIndex, tracks.size() - 1));
        AtomicReference<Throwable> failure = new AtomicReference<>();
        boolean done = HostWorker.get().submitAndAwait(() -> {
            try {
                submitOnHost(tracks, start);
            } catch (Throwable t) {
                failure.set(t);
            }
        }, 20_000L);
        if (!done) throw new IllegalStateException("宿主交互线程未响应");
        if (failure.get() != null) throw new IllegalStateException(HostDb.brief(failure.get()), failure.get());
    }

    private static void submitOnHost(List<TrackRecord> tracks, int startIndex) throws Exception {
        HostPlayback.arm();
        ClassLoader loader = HostQueue.class.getClassLoader();
        Class<?> mediaClass = Class.forName(CLS_MEDIA, false, loader);
        var constructor = mediaClass.getConstructor(String.class, String.class, String.class, String.class, String.class, String.class);
        String quality = ConfigStore.getString("playback.json", "audio.quality", "auto").trim();
        StreamServer server = StreamServer.get();
        String base = server == null ? null : server.baseUrl();
        List<Object> items = new ArrayList<>();
        List<TrackRecord> accepted = new ArrayList<>();
        for (TrackRecord track : tracks) {
            String path = null;
            if (track.locallyStored()) {
                try {
                    if (Files.isRegularFile(Path.of(track.localPath()))) path = track.normalizedLocalPath();
                } catch (Throwable ignored) { }
            }
            if (path == null && base != null && !"local".equals(track.platform())) {
                path = base + "/lx/" + track.id() + "?q=" + (quality == null || quality.isBlank() ? "auto" : quality);
            }
            if (path == null) continue;
            items.add(constructor.newInstance("lx:" + track.id(), track.title(), track.artist(), track.album(),
                    track.artist(), path));
            accepted.add(track);
        }
        if (items.isEmpty()) throw new IllegalStateException("没有可播放的曲目地址");
        int index = Math.max(0, Math.min(startIndex, items.size() - 1));
        Class<?> controllerClass = Class.forName(CLS_CONTROLLER, false, loader);
        Object controller = controllerClass.getField("INSTANCE").get(null);
        Method setQueue = controllerClass.getMethod("setPlaybackQueue", List.class, int.class);
        Method play = controllerClass.getMethod("play");
        setQueue.invoke(controller, List.copyOf(items), index);
        play.invoke(controller);
        Log.i(TAG, "已提交原生播放队列：队列 " + items.size() + " 首，起始 " + (index + 1) + "，首曲 " + accepted.get(index).title());
    }
}
