package com.lxs4spw.lx;

import com.lxs4spw.lx.catalog.CatalogSearch;
import com.lxs4spw.lx.core.PluginPaths;
import com.lxs4spw.lx.library.CoverService;
import com.lxs4spw.lx.library.TrackStore;
import com.lxs4spw.lx.stream.StreamServer;
import org.junit.jupiter.api.Test;

import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CoverServiceTest {
    @Test
    void normalizesPlatformCoverTemplates() {
        assertEquals("https://img1.kuwo.cn/star/albumcover/120/s3s94/93/211513640.jpg",
                CoverService.normalize("120/s3s94/93/211513640.jpg", "kw"));
        assertEquals("http://imge.kugou.com/stdmusic/500/20230920/20230920142503632013.jpg",
                CoverService.normalize("http://imge.kugou.com/stdmusic/{size}/20230920/20230920142503632013.jpg", "kg"));
    }

    @Test
    void downloadsCoversFromEveryPlatform() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_COVER_LIVE")),
                "set SPW_LX_COVER_LIVE=1 to run cover integration");
        var temp = Files.createTempDirectory("spw-lx-cover-test");
        PluginPaths.setDataDir(temp);
        TrackStore.init(temp);
        List<CatalogSearch.PlaylistResult> playlists = List.of(
                CatalogSearch.playlist("kw", "https://www.kuwo.cn/playlist_detail/2886046289", 3),
                CatalogSearch.playlist("tx", "https://y.qq.com/n/yqq/playlist/7217720898.html", 3),
                CatalogSearch.playlist("wy", "https://music.163.com/#/playlist?id=3778678", 3),
                CatalogSearch.playlist("mg", "https://music.migu.cn/v3/music/playlist/161044573", 3),
                CatalogSearch.playlist("kg", "https://www.kugou.com/yy/special/single/6409645.html", 3)
        );
        for (CatalogSearch.PlaylistResult playlist : playlists) {
            TrackStore.putAll(playlist.tracks());
            byte[] cover = CoverService.coverForTrack(playlist.tracks().get(0).id());
            assertNotNull(cover, playlist.platform() + " cover should be downloaded");
            assertTrue(cover.length > 1000, playlist.platform() + " cover should be non-trivial");
            assertTrue(isImage(cover), playlist.platform() + " cover should be an image");
            System.out.println("COVER_OK " + playlist.platform() + " bytes=" + cover.length);
        }
    }

    @Test
    void servesCoverThroughLoopbackEndpoint() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_COVER_LIVE")),
                "set SPW_LX_COVER_LIVE=1 to run cover endpoint integration");
        var temp = Files.createTempDirectory("spw-lx-cover-server-test");
        PluginPaths.setDataDir(temp);
        TrackStore.init(temp);
        var playlist = CatalogSearch.playlist("wy", "https://music.163.com/#/playlist?id=3778678", 3);
        TrackStore.putAll(playlist.tracks());
        StreamServer.start();
        try {
            String url = StreamServer.get().coverUrl(playlist.tracks().get(0).id());
            assertNotNull(url);
            HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(20_000);
            assertEquals(200, connection.getResponseCode());
            assertTrue(connection.getContentType().startsWith("image/"));
            byte[] body = connection.getInputStream().readAllBytes();
            assertTrue(body.length > 1000);
            assertTrue(isImage(body));
            connection.disconnect();
            System.out.println("COVER_ENDPOINT_OK bytes=" + body.length);
        } finally {
            StreamServer.stop();
        }
    }
    private static boolean isImage(byte[] bytes) {
        return bytes.length > 4 && ((bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8)
                || (bytes[0] == (byte) 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G')
                || (bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F')
                || (bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'));
    }
}
