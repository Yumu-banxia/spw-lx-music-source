package com.lxs4spw.lx.core;

import com.xuncorp.spw.workshop.api.WorkshopApi;
import com.xuncorp.spw.workshop.api.config.ConfigHelper;

/** 插件配置读写。所有方法均吞掉宿主配置接口偶发异常，返回调用方给定的默认值。 */
public final class ConfigStore {
    private ConfigStore() {}

    public static synchronized String getString(String file, String key, String fallback) {
        try {
            String v = WorkshopApi.manager().createConfigManager().getConfig(file).get(key, fallback);
            return v == null ? fallback : v;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    public static synchronized int getInt(String file, String key, int fallback) {
        try {
            String v = getString(file, key, String.valueOf(fallback));
            return Integer.parseInt(v.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    public static synchronized long getLong(String file, String key, long fallback) {
        try {
            String value = getString(file, key, String.valueOf(fallback));
            return Long.parseLong(value.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }
    public static synchronized boolean getBoolean(String file, String key, boolean fallback) {
        try {
            Boolean v = WorkshopApi.manager().createConfigManager().getConfig(file).get(key, fallback);
            return v == null ? fallback : v;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    public static synchronized void setString(String file, String key, String value) {
        try {
            ConfigHelper config = WorkshopApi.manager().createConfigManager().getConfig(file);
            config.set(key, value == null ? "" : value);
            config.save();
        } catch (Throwable ignored) {
        }
    }
}
