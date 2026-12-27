package com.lxs4spw.lx.core;

import java.nio.file.Files;
import java.nio.file.Path;

/** 配置/数据目录解析。 */
public final class PluginPaths {
    private static volatile Path dataDir;

    private PluginPaths() {}

    public static Path dataDir() {
        Path cached = dataDir;
        if (cached != null) return cached;
        String override = System.getProperty("spw.lx.data.dir", "").trim();
        if (!override.isEmpty()) {
            Path path = Path.of(override).toAbsolutePath().normalize();
            try { Files.createDirectories(path); } catch (Throwable ignored) { }
            dataDir = path;
            return path;
        }
        Path resolved;
        try {
            Path config = com.xuncorp.spw.workshop.api.WorkshopApi.manager()
                    .createConfigManager().getConfig().getConfigPath();
            Path parent = config == null ? null : config.getParent();
            resolved = parent != null ? parent : fallback();
        } catch (Throwable ignored) {
            resolved = fallback();
        }
        try {
            Files.createDirectories(resolved);
        } catch (Throwable ignored) {
        }
        dataDir = resolved;
        return resolved;
    }

    public static synchronized void setDataDir(Path path) {
        dataDir = path == null ? null : path.toAbsolutePath().normalize();
        if (dataDir != null) try { Files.createDirectories(dataDir); } catch (Throwable ignored) { }
    }
    private static Path fallback() {
        return Path.of(System.getProperty("user.home", "."), ".spw-lx-music-source");
    }
}
