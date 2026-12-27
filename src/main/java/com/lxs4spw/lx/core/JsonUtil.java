package com.lxs4spw.lx.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;

/** Gson 与 JsonObject 的小型辅助集合。 */
public final class JsonUtil {
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private JsonUtil() {}

    public static JsonObject object(String text) {
        JsonElement parsed = JsonParser.parseString(text);
        if (!parsed.isJsonObject()) throw new IllegalArgumentException("JSON 顶层不是对象");
        return parsed.getAsJsonObject();
    }

    public static JsonObject objectOrNull(JsonElement value) {
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }

    public static JsonArray arrayOrNull(JsonElement value) {
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
    }

    public static JsonObject obj(JsonObject parent, String key) {
        if (parent == null) return null;
        return objectOrNull(parent.get(key));
    }

    public static JsonArray arr(JsonObject parent, String key) {
        if (parent == null) return null;
        return arrayOrNull(parent.get(key));
    }

    public static String str(JsonObject parent, String key) {
        return str(parent, key, "");
    }

    public static String str(JsonObject parent, String key, String fallback) {
        if (parent == null) return fallback;
        JsonElement v = parent.get(key);
        if (v == null || v.isJsonNull()) return fallback;
        if (v.isJsonPrimitive()) return v.getAsJsonPrimitive().isString()
                ? v.getAsString()
                : v.toString();
        return fallback;
    }

    public static long num(JsonObject parent, String key) {
        return num(parent, key, 0L);
    }

    public static long num(JsonObject parent, String key, long fallback) {
        if (parent == null) return fallback;
        JsonElement v = parent.get(key);
        if (v == null || v.isJsonNull() || !v.isJsonPrimitive()) return fallback;
        try {
            JsonPrimitive p = v.getAsJsonPrimitive();
            if (p.isNumber()) return p.getAsBigDecimal().longValue();
            if (p.isString()) {
                String s = p.getAsString().trim();
                if (s.isEmpty()) return fallback;
                return new BigDecimal(s).longValue();
            }
        } catch (RuntimeException ignored) {
            return fallback;
        }
        return fallback;
    }

    public static boolean bool(JsonObject parent, String key, boolean fallback) {
        if (parent == null) return fallback;
        JsonElement v = parent.get(key);
        if (v == null || v.isJsonNull() || !v.isJsonPrimitive()) return fallback;
        try {
            return v.getAsBoolean();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    public static JsonObject deepCopy(JsonObject source) {
        return source == null ? null : JsonParser.parseString(GSON.toJson(source)).getAsJsonObject();
    }

    public static String pretty(JsonElement element) {
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(element);
    }

    public static String brief(JsonElement element, int limit) {
        String s = element == null ? "null" : element.toString();
        return s.length() <= limit ? s : s.substring(0, limit) + "…";
    }
}
