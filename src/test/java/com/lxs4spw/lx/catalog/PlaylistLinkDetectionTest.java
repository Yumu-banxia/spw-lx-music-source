package com.lxs4spw.lx.catalog;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlaylistLinkDetectionTest {
    @Test
    void detectsEverySupportedPlatformFromShareText() {
        assertEquals("kw", CatalogSearch.detectPlaylistPlatform("复制打开酷我 https://www.kuwo.cn/playlist_detail/2886046289"));
        assertEquals("kg", CatalogSearch.detectPlaylistPlatform("酷狗分享 https://www.kugou.com/yy/special/single/6409645.html"));
        assertEquals("tx", CatalogSearch.detectPlaylistPlatform("QQ 音乐 https://i.y.qq.com/n2/m/share/details/taoge.html?id=7217720898"));
        assertEquals("wy", CatalogSearch.detectPlaylistPlatform("网易云分享 https://music.163.com/#/playlist?id=3778678"));
        assertEquals("mg", CatalogSearch.detectPlaylistPlatform("咪咕 https://music.migu.cn/v3/music/playlist/161044573"));
    }

    @Test
    void detectsShortDomainsAndKugouIdentifiers() {
        assertEquals("wy", CatalogSearch.detectPlaylistPlatform("https://163cn.tv/example"));
        assertEquals("kg", CatalogSearch.detectPlaylistPlatform("collection_abc_def_ghi_jkl"));
        assertEquals("kg", CatalogSearch.detectPlaylistPlatform("id_6409645"));
    }

    @Test
    void extractsFirstUrlAndTrimsSharePunctuation() {
        assertEquals("https://www.kuwo.cn/playlist_detail/2886046289",
                CatalogSearch.extractPlaylistInput("分享链接：https://www.kuwo.cn/playlist_detail/2886046289，复制打开", "kw"));
    }

    @Test
    void preservesNeteaseTokenSuffix() {
        String value = CatalogSearch.extractPlaylistInput(
                "https://music.163.com/#/playlist?id=49899154###MUSIC_U=test-token", "wy");
        assertEquals("https://music.163.com/#/playlist?id=49899154###MUSIC_U=test-token", value);
    }
}
