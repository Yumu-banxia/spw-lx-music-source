package com.lxs4spw.lx;

import com.lxs4spw.lx.catalog.CatalogSearch;
import com.lxs4spw.lx.download.DownloadManager;
import com.lxs4spw.lx.download.DownloadTask;
import com.lxs4spw.lx.library.CatalogPlatforms;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.library.TrackStore;
import com.lxs4spw.lx.source.LxSourceEngine;
import com.lxs4spw.lx.source.ScriptRepository;
import com.lxs4spw.lx.source.SourceManager;
import com.lxs4spw.lx.stream.StreamServer;
import org.junit.jupiter.api.Test;

import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class RealSourceIntegrationTest {
    @Test
    void realLocalSourceResolvesSearchResult() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_LIVE")), "set SPW_LX_LIVE=1 to run");
        var script = ScriptRepository.loadConfigured();
        List<TrackRecord> tracks = CatalogSearch.search("wy", "周杰伦 晴天", 3);
        assertFalse(tracks.isEmpty(), "search should return tracks");
        TrackRecord first = tracks.get(0);
        try (LxSourceEngine engine = new LxSourceEngine(script)) {
            assertTrue(engine.supportsPlatform("wy"), "script should declare wy");
            String url = engine.resolveMusicUrl("wy", "128k", first.oldMusicInfo());
            assertTrue(url.startsWith("http://") || url.startsWith("https://"));
            System.out.println("REAL_SOURCE_URL_OK host=" + URI.create(url).getHost());
        }
    }

    @Test
    void loopbackRangeReturnsAudioProbe() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_LIVE")), "set SPW_LX_LIVE=1 to run");
        List<TrackRecord> tracks = CatalogSearch.search("wy", "周杰伦 晴天", 3);
        assumeFalse(tracks.isEmpty(), "search should return tracks");
        var temp = Files.createTempDirectory("spw-lx-range-test");
        TrackStore.init(temp);
        TrackStore.putAll(List.of(tracks.get(0)));
        SourceManager.reload();
        try {
            int port = StreamServer.start();
            assertTrue(port > 0, "stream server should bind");
            String url = StreamServer.get().url(tracks.get(0).id(), "128k");
            HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setRequestProperty("Range", "bytes=0-0");
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(45_000);
            assertEquals(206, connection.getResponseCode());
            assertNotNull(connection.getHeaderField("Content-Range"));
            assertTrue(connection.getHeaderField("Content-Range").startsWith("bytes 0-0/"));
            assertEquals(1, connection.getInputStream().readAllBytes().length);
            connection.disconnect();
        } finally {
            StreamServer.stop();
            SourceManager.close();
        }
    }

    @Test
    void allDeclaredCatalogPlatformsSearchAndResolve() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_LIVE")), "set SPW_LX_LIVE=1 to run");
        var script = ScriptRepository.loadConfigured();
        try (LxSourceEngine engine = new LxSourceEngine(script)) {
            int resolvedPlatforms = 0;
            for (String platform : CatalogPlatforms.ALL) {
                if (!engine.supportsPlatform(platform)) {
                    System.out.println("PLATFORM_SKIP " + platform + " (not declared by source)");
                    continue;
                }
                List<TrackRecord> tracks = CatalogSearch.search(platform, "周杰伦 晴天", 3);
                assertFalse(tracks.isEmpty(), platform + " search should return tracks");
                boolean resolved = false;
                Throwable last = null;
                for (TrackRecord track : tracks) {
                    try {
                        String chosen = SourceManager.pickQuality(engine, track.oldMusicInfo(), "auto");
                        assertNotNull(chosen, platform + " should have a common quality");
                        String url = engine.resolveMusicUrl(platform, chosen, track.oldMusicInfo());
                        assertTrue(url.startsWith("http://") || url.startsWith("https://"));
                        System.out.println("PLATFORM_OK " + platform + " " + URI.create(url).getHost());
                        String lyric = com.lxs4spw.lx.lyrics.LyricService.lyricsFor(track);
                        System.out.println("LYRIC_PROBE " + platform + " length=" + lyric.length());
                        resolved = true;
                        resolvedPlatforms++;
                        break;
                    } catch (Throwable t) {
                        last = t;
                    }
                }
                assertTrue(resolved, platform + " source resolve failed: " + last);
            }
            assertTrue(resolvedPlatforms > 0, "at least one declared platform should resolve");
        }
    }

    @Test
    void allDeclaredPlatformsPassRangeProbe() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_LIVE")), "set SPW_LX_LIVE=1 to run");
        var temp = Files.createTempDirectory("spw-lx-all-range");
        TrackStore.init(temp);
        SourceManager.reload();
        try (LxSourceEngine engine = SourceManager.ensureLoaded()) {
            int port = StreamServer.start();
            assertTrue(port > 0);
            int checked = 0;
            for (String platform : CatalogPlatforms.ALL) {
                if (!engine.supportsPlatform(platform)) continue;
                List<TrackRecord> tracks = CatalogSearch.search(platform, "周杰伦 晴天", 3);
                assertFalse(tracks.isEmpty());
                Throwable last = null;
                boolean ok = false;
                for (TrackRecord track : tracks) {
                    try {
                        TrackStore.putAll(List.of(track));
                        String quality = SourceManager.pickQuality(engine, track.oldMusicInfo(), "auto");
                        assertNotNull(quality);
                        String url = StreamServer.get().url(track.id(), quality);
                        HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
                        c.setRequestProperty("Range", "bytes=0-0");
                        c.setConnectTimeout(15000);
                        c.setReadTimeout(45000);
                        int status = c.getResponseCode();
                        String range = c.getHeaderField("Content-Range");
                        int n = c.getInputStream().readAllBytes().length;
                        c.disconnect();
                        assertEquals(206, status, platform + " status");
                        assertNotNull(range, platform + " content-range");
                        assertTrue(range.startsWith("bytes 0-0/"), platform + " range=" + range);
                        assertEquals(1, n, platform + " body length");
                        System.out.println("RANGE_OK " + platform + " " + range);
                        checked++;
                        ok = true;
                        break;
                    } catch (Throwable t) {
                        last = t;
                    }
                }
                assertTrue(ok, platform + " range probe failed: " + last);
            }
            assertTrue(checked > 0);
        } finally {
            StreamServer.stop();
            SourceManager.close();
        }
    }
    @Test
    void networkImportedSourceResolvesSearchResult() throws Exception {
        String url = System.getenv("SPW_LX_SOURCE_URL");
        assumeTrue(url != null && (url.startsWith("http://") || url.startsWith("https://")),
                "set SPW_LX_SOURCE_URL to run network import test");
        var script = ScriptRepository.loadFromUrl(url, "", 0);
        List<TrackRecord> tracks = CatalogSearch.search("wy", "周杰伦 晴天", 3);
        assertFalse(tracks.isEmpty());
        try (LxSourceEngine engine = new LxSourceEngine(script)) {
            assertTrue(engine.supportsPlatform("wy"));
            String chosen = SourceManager.pickQuality(engine, tracks.get(0).oldMusicInfo(), "auto");
            assertNotNull(chosen);
            String resolved = engine.resolveMusicUrl("wy", chosen, tracks.get(0).oldMusicInfo());
            assertTrue(resolved.startsWith("http://") || resolved.startsWith("https://"));
            System.out.println("NETWORK_SOURCE_OK name=" + engine.scriptName() + " platform=wy quality=" + chosen);
        }
    }
    @Test
    void actualLxDatabaseImportsWithoutModification() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_LIVE")), "set SPW_LX_LIVE=1 to run");
        var db = com.lxs4spw.lx.core.DataPaths.defaultLxDatabase();
        assumeTrue(Files.isRegularFile(db), "LX Music database not present");
        var result = com.lxs4spw.lx.library.PlaylistImporter.importLxDatabase(db);
        assumeFalse(result.tracks().isEmpty(), "local LX database has no supported tracks");
        assertFalse(result.playlists().isEmpty());
        assertTrue(result.playlists().stream().allMatch(p -> !p.trackIds().isEmpty()));
        System.out.println("LX_DB_IMPORT_OK " + result.summary());
    }
    @Test
    void downloadsOneTrackFromRealSource() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_LIVE")), "set SPW_LX_LIVE=1 to run");
        var temp = Files.createTempDirectory("spw-lx-real-download");
        com.lxs4spw.lx.core.PluginPaths.setDataDir(temp.resolve("data"));
        TrackStore.init(temp);
        DownloadManager.setPersistenceDirectory(temp.resolve("state"));
        DownloadManager.start();
        DownloadManager.setDownloadDirectory(temp.resolve("downloads"));
        try {
            List<TrackRecord> tracks = CatalogSearch.search("wy", "周杰伦 晴天", 1);
            assumeFalse(tracks.isEmpty());
            TrackRecord track = tracks.get(0);
            TrackStore.putAll(List.of(track));
            var tasks = DownloadManager.enqueue(List.of(track), "128k");
            assertEquals(1, tasks.size());
            DownloadManager.awaitIdle(60_000);
            DownloadTask task = DownloadManager.snapshot().get(0);
            assertEquals(DownloadTask.Status.COMPLETED, task.status(), task.error());
            assertTrue(Files.size(Path.of(task.filePath())) > 100_000, "downloaded audio should be non-trivial");
            byte[] audioBytes = Files.readAllBytes(Path.of(task.filePath()));
            String tagProbe = new String(audioBytes, java.nio.charset.StandardCharsets.ISO_8859_1);
            assertTrue(tagProbe.contains("TIT2") || tagProbe.contains("TITLE="), "audio tags should be written");
            Path audio = Path.of(task.filePath());
            String fileName = audio.getFileName().toString();
            int dot = fileName.lastIndexOf('.');
            Path lyricSidecar = audio.resolveSibling((dot > 0 ? fileName.substring(0, dot) : fileName) + ".lrc");
            assertTrue(Files.isRegularFile(lyricSidecar) && Files.size(lyricSidecar) > 20, "lyric sidecar should be written");
            var stored = TrackStore.get(track.id());
            assertNotNull(stored);
            assertFalse(stored.localPath().isBlank());
            System.out.println("REAL_DOWNLOAD_OK bytes=" + Files.size(Path.of(task.filePath())));
        } finally {
            DownloadManager.shutdown();
        }
    }
    @Test
    void readsLyricsForRealTrack() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_LIVE")), "set SPW_LX_LIVE=1 to run");
        List<TrackRecord> tracks = CatalogSearch.search("wy", "周杰伦 晴天", 1);
        assumeFalse(tracks.isEmpty());
        String lyric = com.lxs4spw.lx.lyrics.LyricService.lyricsFor(tracks.get(0));
        assertFalse(lyric.isBlank(), "lyric should be available");
        assertTrue(lyric.contains("["), "lyric should include timestamps");
        System.out.println("LYRIC_OK length=" + lyric.length());
    }}
