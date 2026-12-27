package com.lxs4spw.lx.core;

import java.nio.file.Path;

/** 插件与宿主数据目录定位。 */
public final class DataPaths {
    private DataPaths() {}

    public static Path hostDataDir() {
        String appData = System.getenv("APPDATA");
        if (appData != null && !appData.isBlank()) {
            return Path.of(appData, "Salt Player for Windows");
        }
        String xdg = System.getenv("XDG_CONFIG_HOME");
        Path root = xdg != null && !xdg.isBlank()
                ? Path.of(xdg)
                : Path.of(System.getProperty("user.home", "."), ".config");
        return root.resolve("Salt Player for Windows");
    }

    public static Path lxDataDir() {
        String appData = System.getenv("APPDATA");
        Path root = appData != null && !appData.isBlank()
                ? Path.of(appData)
                : Path.of(System.getProperty("user.home", "."), ".config");
        return root.resolve("lx-music-desktop").resolve("LxDatas");
    }

    public static Path defaultSourceIndex() {
        return lxDataDir().resolve("user_api.json");
    }

    public static Path defaultLxDatabase() {
        return lxDataDir().resolve("lx.data.db");
    }

    public static Path defaultDownloadDirectory() {
        String userHome = System.getProperty("user.home", ".");
        return Path.of(userHome, "Music", "SPW LX Music");
    }}
