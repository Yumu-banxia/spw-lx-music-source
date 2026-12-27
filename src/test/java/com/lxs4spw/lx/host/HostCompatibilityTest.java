package com.lxs4spw.lx.host;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import javax.management.ObjectName;
import javax.management.StandardMBean;

import static org.junit.jupiter.api.Assertions.*;

class HostCompatibilityTest {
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
