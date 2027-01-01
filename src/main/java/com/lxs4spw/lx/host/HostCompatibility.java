package com.lxs4spw.lx.host;

import com.lxs4spw.lx.core.Log;
import com.xuncorp.spw.workshop.api.WorkshopApi;

import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import javax.management.ObjectName;

/** 宿主能力状态与诊断。单项能力失败时由调用方降级，不阻断插件整体启动。 */
public final class HostCompatibility {
    public enum CapabilityStatus { AVAILABLE, DEGRADED, UNAVAILABLE }

    public record HostCapability(String id, String label, CapabilityStatus status, String detail) {}

    public record HostDiagnosticsReport(String hostVersion, String pluginVersion, long generatedAt,
                                        List<HostCapability> capabilities, long startedAt, String coverDiagnostics) {
        public HostDiagnosticsReport {
            hostVersion = hostVersion == null ? "" : hostVersion;
            capabilities = capabilities == null ? List.of() : List.copyOf(capabilities);
        }
    }

    private static final String TAG = "compatibility";
    private static final String BUILD = "cover-14";
    private static final Pattern PRIVATE_DETAIL = Pattern.compile(
            "(?i)[\\r\\n]|://|[a-z]:[\\\\/]|\\\\\\\\|(?:^|[\\s=：])/(?:[^/ ]+/)|"
                    + "(?:token|api[_-]?key|password|authorization|cookie|secret)\\s*[:=]|bearer\\s+");
    private static final String LYRICS_MBEAN = "dev.gaboron.spw:type=Lyrics,version=1";
    private static final Map<String, HostCapability> CAPABILITIES = new LinkedHashMap<>();
    private static volatile String hostVersion = "";
    private static String pluginVersion = "未知";
    private static long startedAt;
    private static volatile CoverDiagnostics covers = new CoverDiagnostics();

    private HostCompatibility() {}

    public static void start(String version) {
        start(version, null);
    }

    public static synchronized void start(String version, String runningPluginVersion) {
        hostVersion = version == null ? "" : version;
        pluginVersion = runningPluginVersion == null || runningPluginVersion.isBlank() ? "未知" : runningPluginVersion;
        startedAt = System.currentTimeMillis();
        covers = new CoverDiagnostics();
        CAPABILITIES.clear();
        Log.i(TAG, "开始记录宿主能力：SPW " + (hostVersion.isBlank() ? "未知" : hostVersion));
        Log.i(TAG, "诊断构建：" + BUILD);
    }

    public static CoverDiagnostics covers() {
        return covers;
    }

    public static synchronized void set(String id, String label, CapabilityStatus status, String detail) {
        if (id == null || id.isBlank()) return;
        if (detail != null && PRIVATE_DETAIL.matcher(detail).find()
                && !("stream-loopback".equals(id) && detail.matches("http://127\\.0\\.0\\.1:[0-9]{1,5}"))) {
            detail = "已隐藏可能含敏感信息的详情";
        }
        HostCapability next = new HostCapability(id, label == null ? id : label,
                status == null ? CapabilityStatus.UNAVAILABLE : status, detail == null ? "" : detail);
        HostCapability previous = CAPABILITIES.put(id, next);
        if (previous == null || previous.status() != next.status() || !previous.detail().equals(next.detail())) {
            if (next.status() == CapabilityStatus.UNAVAILABLE) {
                Log.w(TAG, next.label() + " 不可用：" + next.detail());
            } else {
                Log.i(TAG, next.label() + "：" + next.status() + (next.detail().isBlank() ? "" : "，" + next.detail()));
            }
        }
    }

    public static synchronized List<HostCapability> snapshot() {
        return List.copyOf(CAPABILITIES.values());
    }

    public static synchronized HostDiagnosticsReport report() {
        return new HostDiagnosticsReport(hostVersion, pluginVersion, System.currentTimeMillis(),
                List.copyOf(CAPABILITIES.values()), startedAt, covers.report());
    }

    public static synchronized String summary() {
        int available = 0;
        int degraded = 0;
        int unavailable = 0;
        for (HostCapability capability : CAPABILITIES.values()) {
            switch (capability.status()) {
                case AVAILABLE -> available++;
                case DEGRADED -> degraded++;
                case UNAVAILABLE -> unavailable++;
            }
        }
        return "SPW " + (hostVersion.isBlank() ? "未知版本" : hostVersion)
                + "；插件 " + pluginVersion + " (" + BUILD + ")"
                + "；能力 " + available + " 正常 / " + degraded + " 降级 / " + unavailable + " 不可用";
    }

    public static String reportText() {
        HostDiagnosticsReport report = report();
        StringBuilder out = new StringBuilder();
        out.append("宿主诊断\n");
        out.append("SPW：").append(report.hostVersion()).append('\n');
        out.append("插件版本：").append(report.pluginVersion()).append('\n');
        out.append("诊断构建：").append(BUILD).append('\n');
        out.append("运行环境：").append(System.getProperty("os.name")).append(' ')
                .append(System.getProperty("os.arch")).append("，Java ").append(Runtime.version().feature()).append('\n');
        out.append("启动时间：").append(report.startedAt() == 0 ? "未知" : Instant.ofEpochMilli(report.startedAt())).append('\n');
        out.append("生成时间：").append(Instant.ofEpochMilli(report.generatedAt())).append('\n');
        List<HostCapability> ordered = new ArrayList<>(report.capabilities());
        ordered.sort(Comparator.comparing(HostCapability::id));
        for (HostCapability capability : ordered) {
            out.append("- ").append(capability.label()).append("：").append(capability.status());
            if (!capability.detail().isBlank()) out.append("，").append(capability.detail());
            out.append('\n');
        }
        return out.append('\n').append(report.coverDiagnostics()).toString();
    }

    /** 界面共存采用更保守的判断：SPW-Lyrics 已启动或处于待启动状态时均让出宿主页面替换。 */
    public static boolean spwLyricsUiConflict() {
        if (spwLyricsActive()) return true;
        try {
            Object manager = WorkshopApi.manager();
            Class<?> pluginManagerType = Class.forName("org.pf4j.PluginManager", false, manager.getClass().getClassLoader());
            var getPlugin = pluginManagerType.getMethod("getPlugin", String.class);
            Object wrapper = getPlugin.invoke(manager, "spw-lyrics");
            if (wrapper == null) return false;
            Object state = wrapper.getClass().getMethod("getPluginState").invoke(wrapper);
            String value = state == null ? "" : state.toString();
            return "STARTED".equals(value) || "RESOLVED".equals(value);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** SPW-Lyrics 的 JMX 接口只在活动服务存活期间注册。 */
    public static boolean spwLyricsActive() {
        try {
            var server = ManagementFactory.getPlatformMBeanServer();
            ObjectName name = new ObjectName(LYRICS_MBEAN);
            if (!server.isRegistered(name)) return false;
            Object value = server.getAttribute(name, "Active");
            return !(value instanceof Boolean bool) || bool;
        } catch (Throwable t) {
            return false;
        }
    }
}
