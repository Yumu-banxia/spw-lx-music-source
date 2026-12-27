package com.lxs4spw.lx;

import com.lxs4spw.lx.catalog.CatalogSearch;
import com.lxs4spw.lx.library.TrackRecord;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PlatformPlaylistImportTest {
    @Test
    void importsPublicPlaylistFromEveryPlatform() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_PLAYLIST_LIVE")),
                "set SPW_LX_PLAYLIST_LIVE=1 to run platform playlist integration");

        assertPlaylist("kw", "https://www.kuwo.cn/playlist_detail/2886046289", "酷我");
        assertPlaylist("tx", "https://y.qq.com/n/yqq/playlist/7217720898.html", "QQ");
        assertPlaylist("wy", "https://music.163.com/#/playlist?id=3778678", "网易云");
        assertPlaylist("mg", "https://music.migu.cn/v3/music/playlist/161044573", "咪咕");
        assertPlaylist("kg", "https://www.kugou.com/yy/special/single/6409645.html", "酷狗");
    }

    @Test
    void importsNeteasePlaylistBeyondInlineFirstPage() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_PLAYLIST_LIVE")),
                "set SPW_LX_PLAYLIST_LIVE=1 to run Netease playlist integration");
        CatalogSearch.PlaylistResult result = CatalogSearch.playlist(
                "wy", "https://music.163.com/#/playlist?id=49899154", 30);
        assertTrue(result.tracks().size() > 10,
                "Netease playlist detail only returns the first inline page; trackIds must be resolved");
        System.out.println("NETEASE_PLAYLIST_OK tracks=" + result.tracks().size());
    }

    @Test
    void importsKugouPlaylist() throws Exception {
        assumeTrue("1".equals(System.getenv("SPW_LX_PLAYLIST_LIVE")),
                "set SPW_LX_PLAYLIST_LIVE=1 to run Kugou playlist integration");
        assertPlaylist("kg", "https://www.kugou.com/yy/special/single/6409645.html", "酷狗");
    }
    private static void assertPlaylist(String platform, String link, String expectedName) throws Exception {
        CatalogSearch.PlaylistResult result = CatalogSearch.playlist(platform, link, 50);
        assertEquals(platform, result.platform());
        assertFalse(result.name().isBlank());
        assertTrue(result.name().contains(expectedName) || result.tracks().size() > 0,
                platform + " playlist should be resolved");
        List<TrackRecord> tracks = result.tracks();
        assertFalse(tracks.isEmpty(), platform + " playlist should contain tracks");
        TrackRecord first = tracks.get(0);
        assertEquals(platform, first.platform());
        assertFalse(first.title().isBlank());
        assertFalse(first.artist().isBlank());
        assertFalse(first.picUrl().isBlank(), platform + " playlist track should include cover URL");
        System.out.println("PLAYLIST_COVER " + platform + " " + first.picUrl());
        assertTrue(first.durationMs() >= 0);
        System.out.println("PLAYLIST_OK " + platform + " name=" + result.name()
                + " tracks=" + tracks.size() + " first=" + first.title() + " / " + first.artist());
    }
}
