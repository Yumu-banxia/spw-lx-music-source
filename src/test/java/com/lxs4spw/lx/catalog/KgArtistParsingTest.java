package com.lxs4spw.lx.catalog;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KgArtistParsingTest {
    @Test
    void buildsArtistsFromSingersObjects() {
        JsonObject item = new JsonObject();
        JsonArray singers = new JsonArray();
        JsonObject first = new JsonObject();
        first.addProperty("Name", "歌手甲");
        JsonObject second = new JsonObject();
        second.addProperty("SingerName", "歌手乙");
        singers.add(first);
        singers.add(second);
        item.add("Singers", singers);

        assertEquals("歌手甲、歌手乙", CatalogSearch.kgArtistText(item));
    }

    @Test
    void fallsBackToTopLevelSingerName() {
        JsonObject item = new JsonObject();
        item.add("Singers", new JsonArray());
        item.addProperty("SingerName", "甲&乙");

        assertEquals("甲&乙", CatalogSearch.kgArtistText(item));
    }

    @Test
    void acceptsPlainStringSingers() {
        JsonObject item = new JsonObject();
        item.addProperty("Singers", "甲;乙");

        assertEquals("甲;乙", CatalogSearch.kgArtistText(item));
    }
    @Test
    void buildsPlaylistArtistsFromSingerInfoArray() {
        JsonObject item = new JsonObject();
        JsonArray singers = new JsonArray();
        JsonObject first = new JsonObject();
        first.addProperty("name", "甲");
        JsonObject second = new JsonObject();
        second.addProperty("name", "乙");
        singers.add(first);
        singers.add(second);
        item.add("singerinfo", singers);

        assertEquals("甲、乙", CatalogSearch.kgPlaylistArtist(item));
    }}
