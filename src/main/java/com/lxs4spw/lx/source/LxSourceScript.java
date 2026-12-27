package com.lxs4spw.lx.source;

import java.nio.file.Path;

/** LX Music 自定义源脚本的元数据与正文。 */
public record LxSourceScript(
        String name,
        String description,
        String version,
        String author,
        String homepage,
        String script,
        Path origin,
        int index) {

    public LxSourceScript {
        name = text(name, "未命名音源");
        description = text(description, "");
        version = text(version, "");
        author = text(author, "");
        homepage = text(homepage, "");
        script = script == null ? "" : script;
        origin = origin == null ? Path.of("") : origin;
        index = Math.max(0, index);
    }

    public String label() {
        StringBuilder b = new StringBuilder(name);
        if (!version.isBlank()) b.append(" ").append(version);
        if (!author.isBlank()) b.append(" · ").append(author);
        return b.toString();
    }

    private static String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
