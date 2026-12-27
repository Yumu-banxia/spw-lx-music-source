package com.lxs4spw.lx.library;

import java.util.List;

/** 目录层支持的 LX 平台。 */
public final class CatalogPlatforms {
    public static final List<String> ALL = List.of("kw", "kg", "tx", "wy", "mg");

    private CatalogPlatforms() {}

    public static boolean isSupported(String source) {
        return source != null && ALL.contains(source.toLowerCase());
    }

    public static String displayName(String source) {
        return switch (source == null ? "" : source.toLowerCase()) {
            case "kw" -> "酷我音乐";
            case "kg" -> "酷狗音乐";
            case "tx" -> "QQ 音乐";
            case "wy" -> "网易云音乐";
            case "mg" -> "咪咕音乐";
            default -> source == null ? "未知平台" : source;
        };
    }
}
