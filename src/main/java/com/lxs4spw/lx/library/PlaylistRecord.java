package com.lxs4spw.lx.library;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.JsonUtil;

import java.util.ArrayList;
import java.util.List;

/** 持久化歌单映射。ID 使用内部形式，写入宿主时统一追加 lx-pl- 前缀。 */
public record PlaylistRecord(
        String id,
        String name,
        String description,
        List<String> trackIds) {

    public PlaylistRecord {
        id = normalizeId(id);
        name = name == null || name.isBlank() ? "未命名歌单" : name.trim();
        description = description == null ? "" : description.trim();
        List<String> clean = new ArrayList<>();
        if (trackIds != null) {
            for (String trackId : trackIds) {
                if (trackId != null && !trackId.isBlank() && !clean.contains(trackId)) clean.add(trackId);
            }
        }
        trackIds = List.copyOf(clean);
    }

    public static PlaylistRecord search(String query, List<String> trackIds) {
        return new PlaylistRecord("search", "LX 音源 · " + query, "搜索词：" + query, trackIds);
    }

    public PlaylistRecord withTrackIds(List<String> ids) {
        return new PlaylistRecord(id, name, description, ids);
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("name", name);
        o.addProperty("description", description);
        JsonArray array = new JsonArray();
        for (String trackId : trackIds) array.add(trackId);
        o.add("trackIds", array);
        return o;
    }

    public static PlaylistRecord fromJson(JsonObject o) {
        List<String> ids = new ArrayList<>();
        JsonArray array = JsonUtil.arr(o, "trackIds");
        if (array != null) for (var e : array) if (e.isJsonPrimitive()) ids.add(e.getAsString());
        return new PlaylistRecord(JsonUtil.str(o, "id"), JsonUtil.str(o, "name"),
                JsonUtil.str(o, "description"), ids);
    }

    public static PlaylistRecord imported(String sourceName, String name, String description, List<String> ids) {
        String key = (sourceName == null ? "" : sourceName) + "\u0000" + (name == null ? "" : name);
        return new PlaylistRecord("import-" + TrackRecord.shortHash(key), name, description, ids);
    }

    private static String normalizeId(String value) {
        String text = value == null ? "" : value.trim().toLowerCase();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_') out.append(c);
            else if (out.length() == 0 || out.charAt(out.length() - 1) != '-') out.append('-');
        }
        String result = out.toString().replaceAll("-+", "-").replaceAll("^-|-$", "");
        return result.isBlank() ? "list-" + TrackRecord.shortHash(String.valueOf(value)) : result;
    }
}
