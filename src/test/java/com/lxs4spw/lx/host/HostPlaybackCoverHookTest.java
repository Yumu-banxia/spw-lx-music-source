package com.lxs4spw.lx.host;

import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class HostPlaybackCoverHookTest {

    @Test
    void mapsPluginMediaIdsToLoopbackCoverEndpoint() {
        assertEquals("http://127.0.0.1:45331/cover/abc123",
                HostPlaybackCoverHook.coverUrlForMediaId("http://127.0.0.1:45331", "lx:abc123"));
    }

    @Test
    void extractsTrackIdFromLoopbackAudioEndpoint() {
        assertEquals("abc123", HostPlaybackCoverHook.trackIdFromEndpoint(
                "http://127.0.0.1:45331/lx/abc123?q=auto"));
        assertNull(HostPlaybackCoverHook.trackIdFromEndpoint("http://127.0.0.1:45331/cover/abc123"));
        assertNull(HostPlaybackCoverHook.trackIdFromEndpoint(null));
    }

    @Test
    void resolvesMediaKeyFromLoopbackPathWhenIdHasNoLxPrefix() {
        HostPlaybackCoverHook.MediaKey key = HostPlaybackCoverHook.extractMediaKey(List.of(
                "lx-abc123", "Title", "Artist", "Album", "AlbumArtist",
                "http://127.0.0.1:45331/lx/abc123?q=auto"));
        assertNotNull(key);
        assertEquals("lx-abc123", key.mediaId());
        assertEquals("abc123", key.trackId());
    }

    @Test
    void extractsOnlyPluginTrackIds() {
        assertEquals("abc123", HostPlaybackCoverHook.trackIdFromMediaId("lx:abc123"));
        assertNull(HostPlaybackCoverHook.trackIdFromMediaId(null));
        assertNull(HostPlaybackCoverHook.trackIdFromMediaId("abc123"));
        assertNull(HostPlaybackCoverHook.trackIdFromMediaId("lx:"));
    }

    @Test
    void ignoresForeignAndMalformedMediaIds() {
        assertNull(HostPlaybackCoverHook.coverUrlForMediaId("http://127.0.0.1:45331", "abc123"));
        assertNull(HostPlaybackCoverHook.coverUrlForMediaId("http://127.0.0.1:45331", "lx:"));
        assertNull(HostPlaybackCoverHook.coverUrlForMediaId("http://127.0.0.1:45331", "lx:a/b"));
        assertNull(HostPlaybackCoverHook.coverUrlForMediaId("http://127.0.0.1:45331", "lx:a?q=auto"));
        assertNull(HostPlaybackCoverHook.coverUrlForMediaId(null, "lx:abc123"));
        assertNull(HostPlaybackCoverHook.coverUrlForMediaId(" ", "lx:abc123"));
    }
}
