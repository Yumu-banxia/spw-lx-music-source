package com.lxs4spw.lx;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.JsonUtil;
import com.lxs4spw.lx.source.LxRuntimeProfile;
import com.lxs4spw.lx.source.LxSourceEngine;
import com.lxs4spw.lx.source.LxSourceScript;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LxCompatibilityContractTest {
    @Test
    void runtimeProfileMatchesContractAndStableBaselines() throws Exception {
        LxRuntimeProfile profile = LxRuntimeProfile.loadDefault();
        JsonObject index = JsonUtil.object(Files.readString(Path.of("compatibility/lx-music/index.json")));
        JsonObject contract = JsonUtil.object(Files.readString(Path.of("compatibility/lx-music/contract.v2.0.0.json")));
        assertEquals("v2.12.7", profile.latestStable());
        assertEquals("v2.12.6", profile.previousStable());
        assertEquals("2.0.0", profile.protocolVersion());
        assertEquals("2.0.0", JsonUtil.str(contract, "protocolVersion"));
        assertEquals(index.get("latestStable").getAsString(), profile.latestStable());
        assertEquals(index.get("previousStable").getAsString(), profile.previousStable());
        assertFalse(profile.auditDue());
        for (String tag : java.util.List.of(profile.latestStable(), profile.previousStable())) {
            JsonObject baseline = JsonUtil.object(Files.readString(
                    Path.of("compatibility/lx-music/baselines/" + tag + ".json")));
            assertEquals(tag, JsonUtil.str(baseline, "tag"));
            assertEquals(profile.protocolVersion(), JsonUtil.str(baseline, "protocolVersion"));
            assertTrue(JsonUtil.obj(baseline, "files").size() >= 6);
        }
    }

    @Test
    void syntheticFixtureFollowsOfficialCapabilityNormalization() throws Exception {
        String script = resource("/lx-compat/full-surface-source.js");
        LxSourceScript source = new LxSourceScript(
                "兼容夹具", "", "1.0.0", "test", "", script, Path.of("lx-compat-fixture.js"), 0);
        try (LxSourceEngine engine = new LxSourceEngine(source)) {
            assertTrue(engine.supportsAction("wy", "musicUrl"));
            assertFalse(engine.supportsAction("wy", "lyric"));
            assertTrue(engine.supportsAction("local", "lyric"));
            assertTrue(engine.supportsAction("local", "pic"));
            assertEquals(java.util.List.of("128k", "320k"), engine.qualities("wy"));
            assertNotNull(engine.peekUpdateAlert());
            JsonObject report = engine.runtimeEnvironmentReport();
            JsonObject compatibility = JsonUtil.obj(report, "compatibility");
            assertEquals("v2.12.7", JsonUtil.str(compatibility, "latestStable"));
            JsonArray unknown = JsonUtil.arr(compatibility, "unsupportedFields");
            assertTrue(unknown != null && unknown.size() >= 3);
        }
    }

    @Test
    void dynamicProbeAndObservationTemplateExist() throws Exception {
        assertTrue(Files.isRegularFile(Path.of("tools/lx-runtime-probe-source.js")));
        assertTrue(Files.isRegularFile(Path.of("tools/capture-lx-runtime.ps1")));
        JsonObject observation = JsonUtil.object(Files.readString(
                Path.of("compatibility/lx-music/observations/v2.12.7-windows.json")));
        assertEquals("pending-capture", JsonUtil.str(observation, "status"));
        assertEquals("v2.12.7", JsonUtil.str(observation, "tag"));
    }

    private static String resource(String path) throws Exception {
        try (InputStream in = LxCompatibilityContractTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
