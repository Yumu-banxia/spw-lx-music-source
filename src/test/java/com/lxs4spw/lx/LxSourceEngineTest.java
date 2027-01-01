package com.lxs4spw.lx;

import com.google.gson.JsonObject;
import com.lxs4spw.lx.source.LxSourceEngine;
import com.lxs4spw.lx.source.LxSourceScript;
import com.lxs4spw.lx.source.SourceManager;
import com.lxs4spw.lx.source.ScriptRepository;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.zip.Deflater;

import static org.junit.jupiter.api.Assertions.*;

class LxSourceEngineTest {
    private static final String META = """
            /**
             * @name 测试音源
             * @description 单元测试
             * @version 1.0.0
             * @author test
             * @homepage https://example.test
             */
            """;

    @Test
    void initializesAndResolvesPromise() {
        String script = META + """
                const { EVENT_NAMES, on, send } = window.lx;
                on(EVENT_NAMES.request, ({ source, action, info }) => {
                  if (action !== 'musicUrl') return Promise.reject(new Error('bad action'));
                  const digest = lx.utils.crypto.md5(info.musicInfo.songmid + ':' + info.type);
                  const encoded = Buffer.from('5Lit5paH', 'base64').toString('utf8');
                  return Promise.resolve('https://example.test/' + source + '/' + info.type + '/' + digest + '/' + encodeURIComponent(encoded));
                });
                send(EVENT_NAMES.inited, {
                  status: true,
                  sources: {
                    wy: { name: '网易', type: 'music', actions: ['musicUrl'], qualitys: ['320k', '128k'] }
                  }
                });
                """;
        LxSourceScript source = new LxSourceScript("测试音源", "", "1.0.0", "test", "", script, Path.of("test.js"), 0);
        JsonObject info = new JsonObject();
        info.addProperty("source", "wy");
        info.addProperty("songmid", "123");
        info.addProperty("name", "song");
        info.addProperty("singer", "singer");
        info.addProperty("types", "");
        info.add("types", new com.google.gson.JsonArray());
        info.add("_types", new JsonObject());

        try (LxSourceEngine engine = new LxSourceEngine(source)) {
            assertTrue(engine.supportsPlatform("wy"));
            assertFalse(engine.supportsPlatform("kw"));
            assertEquals(java.util.List.of("128k", "320k"), engine.qualities("wy"));
            assertEquals("320k", SourceManager.pickQuality(engine, info, "auto"));
            String url = engine.resolveMusicUrl("wy", "320k", info);
            assertTrue(url.startsWith("https://example.test/wy/320k/"));
            assertTrue(url.endsWith("/%E4%B8%AD%E6%96%87"));
        }
    }

    @Test
    void rejectsInvalidResolvedUrl() {
        String script = META + """
                const { EVENT_NAMES, on, send } = window.lx;
                on(EVENT_NAMES.request, () => Promise.resolve('file:///etc/passwd'));
                send(EVENT_NAMES.inited, {
                  status: true,
                  sources: { kw: { type: 'music', actions: ['musicUrl'], qualitys: ['128k'] } }
                });
                """;
        LxSourceScript source = new LxSourceScript("测试", "", "", "", "", script, Path.of("test.js"), 0);
        JsonObject info = new JsonObject();
        info.addProperty("source", "kw");
        try (LxSourceEngine engine = new LxSourceEngine(source)) {
            assertThrows(IllegalStateException.class, () -> engine.resolveMusicUrl("kw", "128k", info));
        }
    }

    @Test
    void inflatesLxStoredScript() {
        String raw = META + "window.lx && window.lx.send(window.lx.EVENT_NAMES.inited, {});";
        Deflater deflater = new Deflater();
        deflater.setInput(raw.getBytes(StandardCharsets.UTF_8));
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        while (!deflater.finished()) {
            int n = deflater.deflate(buffer);
            out.write(buffer, 0, n);
        }
        deflater.end();
        String stored = "gz_" + Base64.getEncoder().encodeToString(out.toByteArray());
        assertEquals(raw, assertDoesNotThrow(() -> ScriptRepository.decodeStoredScript(stored)));
    }

    @Test
    void supportsLocalLyricAndPicActions() {
        String script = META + """
                const { EVENT_NAMES, on, send } = window.lx;
                on(EVENT_NAMES.request, ({ action }) => {
                  if (action === 'lyric') return Promise.resolve({ lyric: '[00:00.00]hello' });
                  if (action === 'pic') return Promise.resolve('https://example.test/cover.jpg');
                  return Promise.resolve('https://example.test/audio');
                });
                send(EVENT_NAMES.inited, {
                  status: true,
                  sources: { local: { name: 'test', type: 'music', actions: ['musicUrl','lyric','pic'], qualitys: [] } }
                });
                """;
        LxSourceScript source = new LxSourceScript("测试", "", "", "", "", script, Path.of("test.js"), 0);
        JsonObject info = new JsonObject(); info.addProperty("source", "local"); info.addProperty("songmid", "1");
        try (LxSourceEngine engine = new LxSourceEngine(source)) {
            assertTrue(engine.supportsAction("local", "lyric"));
            assertTrue(engine.supportsAction("local", "pic"));
            assertTrue(engine.requestAction("local", "lyric", "128k", info).contains("[00:00.00]hello"));
            assertEquals("https://example.test/cover.jpg", engine.requestAction("local", "pic", "128k", info));
        }
    }

    @Test
    void filtersOnlineActionsAndQualitysLikeOfficialPreload() {
        String script = META + """
                const { EVENT_NAMES, on, send } = window.lx;
                on(EVENT_NAMES.request, () => Promise.resolve('https://example.test/audio'));
                send(EVENT_NAMES.inited, {
                  sources: { wy: { type: 'music', actions: ['musicUrl','lyric','pic'], qualitys: ['128k','unsupported'] } }
                });
                """;
        LxSourceScript source = new LxSourceScript("测试", "", "", "", "", script, Path.of("test.js"), 0);
        try (LxSourceEngine engine = new LxSourceEngine(source)) {
            assertTrue(engine.supportsAction("wy", "musicUrl"));
            assertFalse(engine.supportsAction("wy", "lyric"));
            assertFalse(engine.supportsAction("wy", "pic"));
            assertEquals(java.util.List.of("128k"), engine.qualities("wy"));
        }
    }

    @Test
    void exposesSourceUpdateAlert() {
        String script = META + """
                const { EVENT_NAMES, send } = window.lx;
                send(EVENT_NAMES.updateAlert, {
                  log: '音源 2.0.0 已发布',
                  updateUrl: 'https://example.test/source-update'
                });
                send(EVENT_NAMES.inited, {
                  sources: { wy: { type: 'music', actions: ['musicUrl'], qualitys: ['128k'] } }
                });
                """;
        LxSourceScript source = new LxSourceScript("测试", "", "", "", "", script, Path.of("test.js"), 0);
        try (LxSourceEngine engine = new LxSourceEngine(source)) {
            JsonObject alert = engine.peekUpdateAlert();
            assertNotNull(alert);
            assertEquals("音源 2.0.0 已发布", alert.get("log").getAsString());
            assertEquals("https://example.test/source-update", alert.get("updateUrl").getAsString());
        }
    }

    @Test
    void runtimeProfileIsBoundIntoProbeReport() {
        String script = META + """
                const { EVENT_NAMES, on, send } = window.lx;
                on(EVENT_NAMES.request, () => Promise.resolve('https://example.test/audio'));
                send(EVENT_NAMES.inited, {
                  sources: { wy: { type: 'music', actions: ['musicUrl'], qualitys: ['128k'] } }
                });
                """;
        LxSourceScript source = new LxSourceScript("测试", "", "", "", "", script, Path.of("test.js"), 0);
        try (LxSourceEngine engine = new LxSourceEngine(source)) {
            JsonObject report = engine.runtimeEnvironmentReport();
            JsonObject compatibility = com.lxs4spw.lx.core.JsonUtil.obj(report, "compatibility");
            assertNotNull(compatibility);
            assertEquals("v2.12.7", com.lxs4spw.lx.core.JsonUtil.str(compatibility, "latestStable"));
            assertEquals("2.0.0", com.lxs4spw.lx.core.JsonUtil.str(compatibility, "protocolVersion"));
        }
    }    @Test
    void rejectsOverlongLyricResponse() {
        String script = META + """
                const { EVENT_NAMES, on, send } = window.lx;
                on(EVENT_NAMES.request, () => Promise.resolve({ lyric: 'x'.repeat(51201) }));
                send(EVENT_NAMES.inited, {
                  sources: { local: { type: 'music', actions: ['lyric'], qualitys: [] } }
                });
                """;
        LxSourceScript source = new LxSourceScript("测试", "", "", "", "", script, Path.of("test.js"), 0);
        JsonObject info = new JsonObject(); info.addProperty("source", "local");
        try (LxSourceEngine engine = new LxSourceEngine(source)) {
            assertFalse(engine.supportsAction("local", "musicUrl"));
            assertThrows(IllegalStateException.class, () -> engine.requestAction("local", "lyric", "128k", info));
        }
    }

    @Test
    void dropsInvalidOptionalLyricFields() {
        String script = META + """
                const { EVENT_NAMES, on, send } = window.lx;
                on(EVENT_NAMES.request, () => Promise.resolve({
                  lyric: '[00:00.00]main',
                  tlyric: 'x'.repeat(5121),
                  rlyric: '[00:00.00]roman',
                  lxlyric: 'x'.repeat(8193)
                }));
                send(EVENT_NAMES.inited, {
                  sources: { local: { type: 'music', actions: ['lyric'], qualitys: [] } }
                });
                """;
        LxSourceScript source = new LxSourceScript("测试", "", "", "", "", script, Path.of("test.js"), 0);
        JsonObject info = new JsonObject(); info.addProperty("source", "local");
        try (LxSourceEngine engine = new LxSourceEngine(source)) {
            JsonObject lyric = com.lxs4spw.lx.core.JsonUtil.object(engine.requestAction("local", "lyric", "128k", info));
            assertTrue(lyric.get("tlyric").isJsonNull());
            assertEquals("[00:00.00]roman", lyric.get("rlyric").getAsString());
            assertTrue(lyric.get("lxlyric").isJsonNull());
        }
    }

    @Test
    void exposesDesktopEnvironmentCompatibilityChecks() {
        String script = META + """
                const { EVENT_NAMES, on, send } = window.lx;
                on(EVENT_NAMES.request, () => Promise.resolve('https://example.test/audio'));
                if (typeof document !== 'object' || typeof navigator !== 'object') throw new Error('desktop DOM missing');
                if (typeof require !== 'undefined' || typeof __dirname !== 'undefined') throw new Error('CommonJS leaked');
                send(EVENT_NAMES.inited, {
                  sources: { wy: { type: 'music', actions: ['musicUrl'], qualitys: ['128k'] } }
                });
                """;
        LxSourceScript source = new LxSourceScript("环境探针", "", "1.0.0", "test", "", script, Path.of("test.js"), 0);
        try (LxSourceEngine engine = new LxSourceEngine(source)) {
            JsonObject report = engine.runtimeEnvironmentReport();
            JsonObject checks = com.lxs4spw.lx.core.JsonUtil.obj(report, "checks");
            assertNotNull(checks);
            for (String id : java.util.List.of("lx_structure", "desktop_dom", "invalid_env", "timing_debug", "cjs_require",
                    "api_hook", "util_probe", "util_md5_mismatch", "stack_anomaly", "node_process", "deno_bun", "code_tamper")) {
                assertTrue(com.lxs4spw.lx.core.JsonUtil.bool(checks, id, false), id);
            }
            assertTrue(com.lxs4spw.lx.core.JsonUtil.bool(report, "allPassed", false));
            assertEquals(12, com.lxs4spw.lx.core.JsonUtil.num(report, "localTotal"));
            assertEquals(12, com.lxs4spw.lx.core.JsonUtil.num(report, "localPassed"));
            assertEquals(1, com.lxs4spw.lx.core.JsonUtil.num(report, "serverPassed"));
            assertEquals(1, com.lxs4spw.lx.core.JsonUtil.num(report, "serverTotal"));
            assertEquals(13, com.lxs4spw.lx.core.JsonUtil.num(report, "totalPassed"));
            assertEquals(13, com.lxs4spw.lx.core.JsonUtil.num(report, "totalChecks"));
            assertTrue(report.getAsJsonArray("serverChecks").toString().contains("vm_hash_mismatch"));
            assertTrue(report.get("probeElapsedMs").getAsDouble() < 1500.0);
            assertEquals("desktop", com.lxs4spw.lx.core.JsonUtil.str(report, "environment"));
        }
    }
}
