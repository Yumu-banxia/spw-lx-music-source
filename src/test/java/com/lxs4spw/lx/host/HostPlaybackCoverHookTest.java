package com.lxs4spw.lx.host;

import com.lxs4spw.lx.library.Library;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.library.TrackStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HostPlaybackCoverHookTest {

    @Test
    void resolvesThreeArgumentPlaybackImageUpdate() {
        Method method = HostPlaybackCoverHook.findUpdateImageBitmapMethod(
                ThreeArgumentUpdates.class, FakeMonitor.class, FakeOwner.class);
        assertEquals(List.of(
                FakeMonitor.class.getName(),
                FakeOwner.class.getName(),
                String.class.getName()), HostPlaybackCoverHook.methodParameterTypes(method));
    }

    @Test
    void resolvesFourArgumentPlaybackImageUpdate() {
        Method method = HostPlaybackCoverHook.findUpdateImageBitmapMethod(
                FourArgumentUpdates.class, FakeMonitor.class, FakeOwner.class);
        assertEquals(List.of(
                FakeMonitor.class.getName(),
                FakeOwner.class.getName(),
                String.class.getName(),
                "boolean"), HostPlaybackCoverHook.methodParameterTypes(method));
    }

    @Test
    void invokesEachSupportedSignatureWithTheOriginalOwnerAndMediaId() throws Exception {
        for (Class<?> type : List.of(ThreeArgumentUpdates.class, FourArgumentUpdates.class)) {
            var monitor = new FakeMonitor();
            var owner = new FakeOwner();
            Method method = HostPlaybackCoverHook.findUpdateImageBitmapMethod(type, FakeMonitor.class, FakeOwner.class);
            HostPlaybackCoverHook.invokeImageUpdate(method, monitor, owner, "lx:abc123");
            assertEquals(owner, monitor.owner);
            assertEquals("lx:abc123", monitor.mediaId);
            if (type == FourArgumentUpdates.class) assertTrue(monitor.flag);
        }
    }

    @Test
    void rejectsAmbiguousPlaybackImageUpdateSignatures() {
        assertThrows(IllegalArgumentException.class,
                () -> HostPlaybackCoverHook.findUpdateImageBitmapMethod(
                        AmbiguousUpdates.class, FakeMonitor.class, FakeOwner.class));
    }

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
    void ignoresUnrelatedLxPathsWhenResolvingPlayerMedia() {
        assertNull(HostPlaybackCoverHook.extractMediaKey(List.of("https://example.org/lx/abc123")));
        assertNull(HostPlaybackCoverHook.extractMediaKey(List.of("file:///music/lx/abc123")));
        assertNull(HostPlaybackCoverHook.trackIdFromEndpoint("http://127.0.0.1:45331/lx/abc123/more"));
        var key = HostPlaybackCoverHook.extractMediaKey(List.of(
                "https://example.org/lx/other", "http://127.0.0.1:45331/lx/abc123?q=auto"));
        assertNotNull(key);
        assertEquals("abc123", key.trackId());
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
    void recognizesOnlyRegisteredLibraryIdsEvenWithoutAStreamUrl(@TempDir Path directory) {
        TrackStore.init(directory);
        String id = "mapped_123";
        String mediaId = Library.ID_PREFIX + id;
        String base = "http://127.0.0.1:45331";
        try {
            assertNull(HostPlaybackCoverHook.trackIdFromMediaId(mediaId));
            TrackStore.putAll(List.of(new TrackRecord(id, "local", "Title", "Artist", "Album",
                    1000, "https://example.invalid/cover.png", null, directory.resolve("mapped.flac").toString(), "")));
            assertEquals(id, HostPlaybackCoverHook.trackIdFromMediaId(mediaId));
            assertEquals(base + "/cover/" + id, HostPlaybackCoverHook.coverUrlForMediaId(base, mediaId));
            assertEquals(id, HostCoverHook.oursSongId(mediaId, base));
            var key = HostPlaybackCoverHook.extractMediaKey(List.of(mediaId, directory.resolve("mapped.flac").toString()));
            assertNotNull(key);
            assertEquals(mediaId, key.mediaId());
            assertEquals(id, key.trackId());
            assertNull(HostPlaybackCoverHook.extractMediaKey(List.of("lx-foreign", "file:///music/local.flac")));
            assertNull(HostPlaybackCoverHook.trackIdFromMediaId(mediaId + "/other"));
            assertNull(HostCoverHook.oursSongId("lx-foreign", base));
            var other = HostPlaybackCoverHook.extractMediaKey(List.of(mediaId, "lx-other", base + "/lx/other"));
            assertEquals("lx-other", other.mediaId());
            assertEquals("other", other.trackId());
        } finally {
            TrackStore.clear();
        }
        assertNull(HostPlaybackCoverHook.trackIdFromMediaId(mediaId));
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
    static final class FakeMonitor {
        FakeOwner owner;
        String mediaId;
        boolean flag;
    }
    static final class FakeOwner {}
    static final class ThreeArgumentUpdates {
        static void updateImageBitmap(FakeMonitor monitor, FakeOwner owner, String mediaId) {
            monitor.owner = owner;
            monitor.mediaId = mediaId;
        }
    }
    static final class FourArgumentUpdates {
        static void updateImageBitmap(FakeMonitor monitor, FakeOwner owner, String mediaId, boolean flag) {
            monitor.owner = owner;
            monitor.mediaId = mediaId;
            monitor.flag = flag;
        }
    }
    static final class AmbiguousUpdates {
        static void updateImageBitmap(FakeMonitor monitor, FakeOwner owner, String mediaId) {}
        static void updateImageBitmap(FakeMonitor monitor, FakeOwner owner, String mediaId, boolean local) {}
    }
}
