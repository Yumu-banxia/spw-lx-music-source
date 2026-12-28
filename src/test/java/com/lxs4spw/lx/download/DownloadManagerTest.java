package com.lxs4spw.lx.download;

import com.google.gson.JsonObject;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.library.TrackStore;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DownloadManagerTest {
    private HttpServer server;

    @AfterEach
    void cleanup() {
        DownloadManager.resolverOverride = null;
        DownloadManager.shutdown();
        if (server != null) server.stop(0);
    }

    @Test
    void resumesPartialFlacAndMapsLocalFile() throws Exception {
        byte[] expected = new byte[32 * 1024];
        expected[0] = 'f'; expected[1] = 'L'; expected[2] = 'a'; expected[3] = 'C';
        for (int i = 4; i < expected.length; i++) expected[i] = (byte) (i * 31);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/audio.flac", exchange -> serveRange(exchange, expected));
        server.start();

        Path root = Files.createTempDirectory("lx-download-test");
        Path downloadDir = root.resolve("downloads");
        TrackStore.init(root);
        DownloadManager.start();
        DownloadManager.setDownloadDirectory(downloadDir);

        JsonObject old = new JsonObject();
        old.addProperty("source", "wy"); old.addProperty("songmid", "123"); old.addProperty("name", "测试歌曲");
        old.addProperty("singer", "测试歌手"); old.addProperty("albumName", "专辑"); old.addProperty("interval", "03:00");
        JsonObject types = new JsonObject(); types.add("128k", new JsonObject()); old.add("_types", types);
        TrackRecord track = TrackRecord.fromOldMusicInfo(old);
        TrackStore.putAll(List.of(track));

        Path part = downloadDir.resolve(track.id() + "-" + TrackRecord.shortHash("128k") + ".part");
        Files.createDirectories(downloadDir);
        Files.write(part, Arrays.copyOf(expected, 1024));
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/audio.flac";
        DownloadManager.resolverOverride = (ignored, quality) -> new DownloadManager.Resolved("128k", url);

        var tasks = DownloadManager.enqueue(List.of(track), "128k");
        assertEquals(1, tasks.size());
        DownloadManager.awaitIdle(10_000);
        DownloadTask task = DownloadManager.snapshot().stream().filter(t -> t.trackId().equals(track.id())).findFirst().orElseThrow();
        assertEquals(DownloadTask.Status.COMPLETED, task.status(), task.error());
        assertTrue(task.filePath().endsWith(".flac"));
        assertEquals("测试歌手 - 测试歌曲.flac", Path.of(task.filePath()).getFileName().toString());
        assertArrayEquals(expected, Files.readAllBytes(Path.of(task.filePath())));
        TrackRecord mapped = TrackStore.get(track.id());
        assertNotNull(mapped);
        assertEquals(Path.of(task.filePath()).toAbsolutePath().normalize().toString(), mapped.localPath());
        assertEquals("128k", mapped.downloadedQuality());
        TrackStore.putAll(List.of(track));
        assertEquals(mapped.localPath(), TrackStore.get(track.id()).localPath(), "search re-import must preserve local file");
    }

    private static void serveRange(HttpExchange exchange, byte[] bytes) throws IOException {
        String range = exchange.getRequestHeaders().getFirst("Range");
        int start = 0, end = bytes.length - 1;
        int status = 200;
        if (range != null && range.startsWith("bytes=")) {
            String spec = range.substring(6).trim();
            int dash = spec.indexOf('-');
            start = dash <= 0 ? 0 : Integer.parseInt(spec.substring(0, dash));
            if (dash + 1 < spec.length()) end = Math.min(end, Integer.parseInt(spec.substring(dash + 1)));
            status = 206;
            exchange.getResponseHeaders().add("Content-Range", "bytes " + start + "-" + end + "/" + bytes.length);
        }
        byte[] body = Arrays.copyOfRange(bytes, start, end + 1);
        exchange.getResponseHeaders().add("Content-Type", "audio/flac");
        exchange.sendResponseHeaders(status, body.length);
        try (var out = exchange.getResponseBody()) { out.write(body); }
    }

    @Test
    void restoresPersistedRunningTaskAndResumesPartFile() throws Exception {
        DownloadManager.resetForTests();
        byte[] expected = new byte[8192];
        expected[0] = 'f'; expected[1] = 'L'; expected[2] = 'a'; expected[3] = 'C';
        for (int i = 4; i < expected.length; i++) expected[i] = (byte) (i * 17);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/resume.flac", exchange -> serveRange(exchange, expected));
        server.start();

        Path root = Files.createTempDirectory("lx-download-restore");
        TrackStore.init(root);
        JsonObject old = new JsonObject(); old.addProperty("source", "wy"); old.addProperty("songmid", "456");
        old.addProperty("name", "恢复歌曲"); old.addProperty("singer", "恢复歌手"); old.addProperty("albumName", "专辑");
        old.addProperty("interval", "02:00"); JsonObject types = new JsonObject(); types.add("128k", new JsonObject()); old.add("_types", types);
        TrackRecord track = TrackRecord.fromOldMusicInfo(old);
        TrackStore.putAll(List.of(track));
        DownloadManager.setPersistenceDirectory(root.resolve("data"));
        Files.createDirectories(root.resolve("data"));
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/resume.flac";
        String json = "{\"tasks\":[{\"id\":\"dl-restore\",\"trackId\":\"" + track.id() + "\",\"title\":\"恢复歌曲\",\"artist\":\"恢复歌手\",\"requestedQuality\":\"128k\",\"status\":\"RUNNING\",\"quality\":\"128k\",\"downloaded\":512,\"total\":" + expected.length + ",\"filePath\":\"\",\"error\":\"\",\"createdAt\":1}]}";
        Files.writeString(root.resolve("data").resolve("download-tasks.json"), json, StandardCharsets.UTF_8);
        Path part = root.resolve("downloads").resolve(track.id() + "-" + TrackRecord.shortHash("128k") + ".part");
        Files.createDirectories(part.getParent());
        Files.write(part, Arrays.copyOf(expected, 512));
        DownloadManager.setDownloadDirectory(root.resolve("downloads"));
        DownloadManager.resolverOverride = (ignored, quality) -> new DownloadManager.Resolved("128k", url);
        DownloadManager.start();
        DownloadManager.awaitIdle(10_000);
        DownloadTask task = DownloadManager.snapshot().stream().filter(t -> t.id().equals("dl-restore")).findFirst().orElseThrow();
        assertEquals(DownloadTask.Status.COMPLETED, task.status(), task.error());
        assertArrayEquals(expected, Files.readAllBytes(Path.of(task.filePath())));
    }    @Test
    void rendersConfiguredFileNamePattern() {
        JsonObject old = new JsonObject();
        old.addProperty("source", "kg");
        old.addProperty("songmid", "abc");
        old.addProperty("name", "测试歌曲");
        old.addProperty("singer", "测试歌手");
        old.addProperty("albumName", "测试专辑");
        old.addProperty("interval", "03:00");
        old.add("_types", new JsonObject());
        TrackRecord track = TrackRecord.fromOldMusicInfo(old);

        assertEquals("测试歌手 - 测试歌曲", DownloadManager.renderDownloadFileName(track, "320k", "{artist} - {title}"));
        assertEquals("测试歌曲 [320k] - 测试歌手", DownloadManager.renderDownloadFileName(track, "320k", "{title} [{quality}] - {artist}"));
        assertEquals("酷狗音乐 - 测试专辑 - 测试歌曲", DownloadManager.renderDownloadFileName(track, "flac", "{platform} - {album} - {title}"));
        assertEquals("测试歌手 _ 测试歌曲", DownloadManager.renderDownloadFileName(track, "128k", "{artist} / {title}"));
    }}
