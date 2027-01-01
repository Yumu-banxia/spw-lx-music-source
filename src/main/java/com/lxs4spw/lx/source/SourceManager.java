package com.lxs4spw.lx.source;

import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.ConfigStore;
import com.lxs4spw.lx.core.JsonUtil;
import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.host.HostCompatibility;
import com.lxs4spw.lx.library.CatalogPlatforms;

import java.util.ArrayList;
import java.util.List;

/** 当前活动 LX 音源的生命周期和音质选择。 */
public final class SourceManager {
    private static final String TAG = "source";
    private static final Object LOCK = new Object();
    private static volatile LxSourceEngine engine;
    private static volatile String lastError = "";
    private static volatile String lastLabel = "未载入";
    private static volatile JsonObject lastUpdateAlert;

    private SourceManager() {}

    public static LxSourceEngine reload() {
        synchronized (LOCK) {
            closeLocked();
            try {
                LxSourceScript script = ScriptRepository.loadConfigured();
                LxSourceEngine created = new LxSourceEngine(script);
                engine = created;
                lastLabel = script.label();
                lastError = "";
                lastUpdateAlert = created.peekUpdateAlert();

                // 分享诊断时只列插件识别的平台，不复制脚本自定义名称、作者或异常正文。
                var platforms = CatalogPlatforms.ALL.stream().filter(created::supportsPlatform).toList();
                String sourceSummary = "已载入，支持的目录平台=" + (platforms.isEmpty() ? "无" : String.join(",", platforms));
                HostCompatibility.set("source-engine", "LX 音源引擎", HostCompatibility.CapabilityStatus.AVAILABLE, sourceSummary);
                try {
                    JsonObject environment = created.runtimeEnvironmentReport();
                    int totalPassed = (int) JsonUtil.num(environment, "totalPassed");
                    int totalChecks = (int) JsonUtil.num(environment, "totalChecks");
                    JsonObject checks = JsonUtil.obj(environment, "checks");
                    List<String> failed = new ArrayList<>();
                    for (String id : List.of("lx_structure", "desktop_dom", "invalid_env", "timing_debug", "cjs_require",
                            "api_hook", "util_probe", "util_md5_mismatch", "stack_anomaly", "node_process", "deno_bun", "code_tamper")) {
                        if (!JsonUtil.bool(checks, id, false)) failed.add(id);
                    }
                    double elapsed = environment.has("probeElapsedMs") && environment.get("probeElapsedMs").isJsonPrimitive()
                            ? environment.get("probeElapsedMs").getAsDouble() : 0;
                    String summary = totalPassed + "/" + totalChecks + "，本地 12 项 + 服务端 VM 哈希 1 项，探针 "
                            + String.format(java.util.Locale.ROOT, "%.1f ms", elapsed)
                            + "；" + LxRuntimeProfile.loadDefault().summary()
                            + (failed.isEmpty() ? "" : "；未通过 " + String.join(",", failed));
                    HostCompatibility.set("source-runtime", "LX 运行环境",
                            JsonUtil.bool(environment, "allPassed", false) ? HostCompatibility.CapabilityStatus.AVAILABLE : HostCompatibility.CapabilityStatus.DEGRADED,
                            summary);
                    Log.i(TAG, "音源运行环境检查：" + summary);
                } catch (Throwable probeError) {
                    HostCompatibility.set("source-runtime", "LX 运行环境", HostCompatibility.CapabilityStatus.DEGRADED,
                            "探针失败：" + probeError.getClass().getName());
                }
                Log.i(TAG, "LX 音源" + sourceSummary);
                return created;
            } catch (Throwable t) {
                lastError = t.getMessage() == null ? t.toString() : t.getMessage();
                HostCompatibility.set("source-engine", "LX 音源引擎", HostCompatibility.CapabilityStatus.UNAVAILABLE,
                        "载入失败：" + t.getClass().getName());
                throw new IllegalStateException(lastError, t);
            }
        }
    }

    public static LxSourceEngine ensureLoaded() {
        LxSourceEngine current = engine;
        if (current != null) return current;
        synchronized (LOCK) {
            if (engine == null) return reload();
            return engine;
        }
    }

    public static boolean isLoaded() {
        return engine != null;
    }

    public static String statusText() {
        LxSourceEngine current = engine;
        if (current == null) return lastError.isBlank() ? "LX 音源尚未载入" : "LX 音源载入失败：" + lastError;
        return "当前音源：" + lastLabel + "；支持平台 "
                + String.join("、", current.declaredSources().keySet());
    }

    public static String lastError() {
        return lastError;
    }

    public static String compatibilitySummary() {
        return LxRuntimeProfile.loadDefault().summary();
    }

    public static JsonObject updateAlert() {
        LxSourceEngine current = engine;
        if (current != null) {
            JsonObject currentAlert = current.peekUpdateAlert();
            if (currentAlert != null) lastUpdateAlert = currentAlert;
        }
        return lastUpdateAlert == null ? null : lastUpdateAlert.deepCopy();
    }

    public static void dismissUpdateAlert() {
        lastUpdateAlert = null;
        LxSourceEngine current = engine;
        if (current != null) current.clearUpdateAlert();
    }

    public static void close() {
        synchronized (LOCK) {
            closeLocked();
        }
    }

    private static void closeLocked() {
        lastUpdateAlert = null;
        LxSourceEngine old = engine;
        engine = null;
        if (old != null) {
            try { old.close(); } catch (Throwable ignored) { }
        }
    }

    /**
     * 为曲目选择实际音质：优先配置项，其次在脚本与曲目共同支持列表中按高到低回退。
     * 返回 null 表示两者没有交集。
     */
    public static String pickQuality(LxSourceEngine active, JsonObject oldMusicInfo, String preference) {
        List<String> script = new ArrayList<>();
        String platform = JsonUtil.str(oldMusicInfo, "source");
        for (String q : active.qualities(platform)) if (!script.contains(q)) script.add(q);
        List<String> track = new ArrayList<>();
        JsonObject types = JsonUtil.obj(oldMusicInfo, "_types");
        if (types != null) {
            for (String q : List.of("128k", "320k", "flac", "flac24bit")) {
                if (types.has(q)) track.add(q);
            }
        }
        List<String> common = new ArrayList<>();
        for (String q : List.of("128k", "320k", "flac", "flac24bit")) {
            if (script.contains(q) && track.contains(q)) common.add(q);
        }
        if (preference != null && common.contains(preference)) return preference;
        if (!common.isEmpty()) return common.get(common.size() - 1);
        // 部分平台歌单详情不返回曲目音质字段，按音源声明能力尝试最高音质。
        if (!script.isEmpty()) {
            if (preference != null && script.contains(preference)) return preference;
            return script.get(script.size() - 1);
        }
        return null;
    }
}
