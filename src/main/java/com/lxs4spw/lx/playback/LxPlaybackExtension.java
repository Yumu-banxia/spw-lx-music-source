package com.lxs4spw.lx.playback;

import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.library.TrackStore;
import com.lxs4spw.lx.lyrics.LyricService;
import com.lxs4spw.lx.stream.StreamServer;
import com.xuncorp.spw.workshop.api.PlaybackExtensionPoint;
import org.pf4j.Extension;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 为 LX 映射曲目与下载文件提供歌词。 */
@Extension
public final class LxPlaybackExtension implements PlaybackExtensionPoint {
    @Override
    public String onBeforeLoadLyrics(MediaItem mediaItem) {
        if (SpwLyricsCompat.active()) return null;
        TrackRecord track = findTrack(mediaItem);
        if (track == null) return null;
        Path sidecar = LyricService.sidecarLyrics(track);
        if (sidecar != null && Files.isRegularFile(sidecar)) {
            try {
                String text = Files.readString(sidecar, StandardCharsets.UTF_8);
                if (!text.isBlank()) return text;
            } catch (Throwable ignored) { }
        }
        return null;
    }

    @Override
    public String onAfterLoadLyrics(MediaItem mediaItem) {
        if (SpwLyricsCompat.active()) return null;
        TrackRecord track = findTrack(mediaItem);
        if (track == null) return null;
        String lyric = LyricService.lyricsFor(track);
        return lyric == null || lyric.isBlank() ? null : lyric;
    }

    private static TrackRecord findTrack(MediaItem item) {
        if (item == null) return null;
        String path = item.getPath();
        if (path != null && !path.isBlank()) {
            StreamServer server = StreamServer.get();
            String base = server == null ? null : server.baseUrl();
            if (base != null && path.startsWith(base + "/lx/")) {
                String id = path.substring((base + "/lx/").length());
                int query = id.indexOf('?');
                if (query >= 0) id = id.substring(0, query);
                TrackRecord track = TrackStore.get(id);
                if (track != null) return track;
            }
            String localId = TrackStore.idForLocalPath(path);
            if (localId != null) return TrackStore.get(localId);
        }
        String id = item.getId();
        if (id == null || id.isBlank()) return null;
        if (id.startsWith("lx:")) id = id.substring(3);
        else if (id.startsWith("lx-")) id = id.substring(3);
        return TrackStore.get(id);
    }
}
