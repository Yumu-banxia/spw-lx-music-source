package com.lxs4spw.lx.host;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.OptionalInt;
import javax.management.ObjectName;
import javax.management.StandardMBean;

import static org.junit.jupiter.api.Assertions.*;

class HostCompatibilityTest {
    @Test
    void diagnosticBuildDistinguishesSameVersionAndOmitsPrivateDetails() {
        HostCompatibility.start("1.21.0", "0.6.4");
        HostCompatibility.set("source-engine", "LX 音源引擎", HostCompatibility.CapabilityStatus.UNAVAILABLE,
                "https://example.invalid/secret?token=hidden\nFake line");
        HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.DEGRADED,
                "封面映射失败：C:\\private\\song.flac");
        String text = HostCompatibility.reportText();
        assertTrue(text.contains("诊断构建：cover-14"));
        assertTrue(text.contains("启动时间："));
        assertTrue(text.contains("Mapper：回调=0"));
        assertTrue(text.contains("取图工厂：回调=0"));
        assertTrue(text.contains("启动校准：尚未执行"));
        assertTrue(text.contains("LX 音源引擎：UNAVAILABLE"));
        assertFalse(text.contains("example.invalid"));
        assertFalse(text.contains("hidden"));
        assertFalse(text.contains("Fake line"));
        assertFalse(text.contains("private"));
    }

    @Test
    void keepsReportsStableAndIsolatesWorkFromPriorStartup() {
        HostCompatibility.start("1.21.0", "0.6.4");
        CoverDiagnostics previous = HostCompatibility.covers();
        var before = HostCompatibility.report();
        previous.calibration(OptionalInt.of(7), 9, OptionalInt.of(1), 1);
        previous.repaired(3, 0, 1);
        assertTrue(before.coverDiagnostics().contains("尚未执行"));
        assertTrue(HostCompatibility.reportText().contains("曲目=7/9，歌单=1/1"));
        assertTrue(HostCompatibility.reportText().contains("曲目版本升级=3，专辑=0，艺术家=1"));
        previous.calibration(OptionalInt.empty(), 9, OptionalInt.of(0), 1);
        assertTrue(HostCompatibility.reportText().contains("曲目=读取失败/9，歌单=0/1"));
        HostCompatibility.start("1.21.0", "0.6.4");
        previous.failure(CoverDiagnostics.Event.SAVE_ERROR, new IllegalArgumentException("ignored"));
        previous.calibrationFailed(new IllegalArgumentException("ignored"));
        assertEquals(before.coverDiagnostics(), HostCompatibility.report().coverDiagnostics());
    }

    @Test
    void identifiesTheRunningPluginAndClearsItOnRestart() {
        HostCompatibility.start("1.21.0", "0.6.4-test");
        HostCompatibility.set("cover-row", "列表行封面", HostCompatibility.CapabilityStatus.AVAILABLE, "测试");
        assertEquals("0.6.4-test", HostCompatibility.report().pluginVersion());
        assertTrue(HostCompatibility.summary().contains("插件 0.6.4-test"));
        assertTrue(HostCompatibility.reportText().contains("SPW：1.21.0\n插件版本：0.6.4-test\n"));

        HostCompatibility.start("1.21.0");
        assertTrue(HostCompatibility.snapshot().isEmpty());
        assertFalse(HostCompatibility.summary().contains("0.6.4-test"));
        assertTrue(HostCompatibility.reportText().contains("插件版本：未知"));
    }

    @Test
    void tracksCapabilitySummaryAndReport() {
        HostCompatibility.start("1.20.0-test");
        HostCompatibility.set("a", "能力 A", HostCompatibility.CapabilityStatus.AVAILABLE, "正常");
        HostCompatibility.set("b", "能力 B", HostCompatibility.CapabilityStatus.DEGRADED, "使用回退");
        HostCompatibility.set("c", "能力 C", HostCompatibility.CapabilityStatus.UNAVAILABLE, "锚点失效");

        assertEquals(3, HostCompatibility.snapshot().size());
        assertTrue(HostCompatibility.summary().contains("1 正常 / 1 降级 / 1 不可用"));
        assertTrue(HostCompatibility.reportText().contains("能力 B：DEGRADED，使用回退"));
        assertTrue(HostCompatibility.reportText().contains("能力 C：UNAVAILABLE，锚点失效"));
    }

    @Test
    void detectsActiveSpwLyricsMBean() throws Exception {
        ObjectName name = new ObjectName("dev.gaboron.spw:type=Lyrics,version=1");
        var server = ManagementFactory.getPlatformMBeanServer();
        assertFalse(HostCompatibility.spwLyricsActive());
        server.registerMBean(new StandardMBean(new Probe(), ProbeMBean.class), name);
        try {
            assertTrue(HostCompatibility.spwLyricsActive());
            assertTrue(HostCompatibility.spwLyricsActive());
            assertTrue(HostCompatibility.spwLyricsUiConflict());
        } finally {
            server.unregisterMBean(name);
        }
        assertFalse(HostCompatibility.spwLyricsActive());
    }

    public interface ProbeMBean {
        boolean getActive();
    }

    public static final class Probe implements ProbeMBean {
        @Override
        public boolean getActive() { return true; }
    }
}
