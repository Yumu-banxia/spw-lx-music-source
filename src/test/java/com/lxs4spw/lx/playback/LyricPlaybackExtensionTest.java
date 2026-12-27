package com.lxs4spw.lx.playback;

import com.google.gson.JsonObject;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.library.TrackStore;
import com.xuncorp.spw.workshop.api.PlaybackExtensionPoint;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LyricPlaybackExtensionTest {
    @Test
    void returnsSidecarLyricsBeforeDefaultLoader() throws Exception {
        Path dir = Files.createTempDirectory("lx-lyric-extension");
        TrackStore.init(dir);
        Path audio = dir.resolve("song.flac");
        Files.write(audio, new byte[]{'f','L','a','C'});
        Files.writeString(dir.resolve("song.lrc"), "[00:00.00]hello", StandardCharsets.UTF_8);
        JsonObject old = new JsonObject(); old.addProperty("source", "wy"); old.addProperty("songmid", "1");
        TrackRecord track = new TrackRecord("abc", "wy", "song", "artist", "album", 1000, "", old)
                .withLocalPath(audio.toString(), "128k");
        TrackStore.putAll(List.of(track));
        PlaybackExtensionPoint.MediaItem item = new PlaybackExtensionPoint.MediaItem(
                "song", "artist", "album", "artist", audio.toString());
        LxPlaybackExtension extension = new LxPlaybackExtension();
        assertEquals("[00:00.00]hello", extension.onBeforeLoadLyrics(item));
        TrackRecord remote = new TrackRecord("remote", "wy", "remote", "artist", "album", 1000, "", old);
        TrackStore.putAll(List.of(remote));
        assertNull(extension.onBeforeLoadLyrics(new PlaybackExtensionPoint.MediaItem(
                "remote", "artist", "album", "artist", "C:\\not-found.flac")));
    }
}
