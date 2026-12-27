package com.lxs4spw.lx;

import com.lxs4spw.lx.source.LxSourceEngine;
import com.lxs4spw.lx.source.LxSourceScript;
import com.lxs4spw.lx.source.ScriptRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.Deflater;

import static org.junit.jupiter.api.Assertions.*;

class RemoteSourceImportTest {
    private static final String META = """
            /**
             * @name 网络测试音源
             * @description remote
             * @version 2.0.0
             * @author tester
             * @homepage https://example.test
             */
            """;

    private HttpServer server;
    private String base;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/script.js", exchange -> respond(exchange, 200, "application/javascript",
                rawScript()));
        server.createContext("/deny", exchange -> respond(exchange, 404, "text/plain", "missing"));
        String compressed = compress(rawScript());
        server.createContext("/stored.txt", exchange -> respond(exchange, 200, "text/plain", compressed));
        String index = "{\"userApis\":[{\"name\":\"索引网络音源\",\"script\":\"" + compressed.replace("\"", "\\\"") + "\"}]}";
        server.createContext("/index.json", exchange -> respond(exchange, 200, "application/json", index));
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void importsRawJavaScriptFromUrl() {
        LxSourceScript script = assertDoesNotThrow(() ->
                ScriptRepository.loadFromUrl(base + "/script.js?key=test-secret", "", 0));
        assertEquals("网络测试音源", script.name());
        assertTrue(script.script().contains("EVENT_NAMES"));
        try (LxSourceEngine engine = new LxSourceEngine(script)) {
            assertTrue(engine.supportsPlatform("kw"));
        }
    }

    @Test
    void importsStoredGzAndIndexJsonFromUrl() {
        LxSourceScript stored = assertDoesNotThrow(() ->
                ScriptRepository.loadFromUrl(base + "/stored.txt", "", 0));
        assertEquals("网络测试音源", stored.name());
        LxSourceScript indexed = assertDoesNotThrow(() ->
                ScriptRepository.loadFromUrl(base + "/index.json", "索引网络", 0));
        assertEquals("索引网络音源", indexed.name());
    }

    @Test
    void hidesQuerySecretInErrors() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                ScriptRepository.loadFromUrl(base + "/deny?key=test-secret", "", 0));
        assertFalse(error.getMessage().contains("test-secret"));
        assertTrue(error.getMessage().contains("/deny"));
        java.io.StringWriter trace = new java.io.StringWriter();
        error.printStackTrace(new java.io.PrintWriter(trace));
        assertFalse(trace.toString().contains("test-secret"), "stack trace must hide URL query secret");
    }

    private static String rawScript() {
        return META + """
                const { EVENT_NAMES, on, send } = window.lx;
                on(EVENT_NAMES.request, () => Promise.resolve('https://example.test/audio'));
                send(EVENT_NAMES.inited, {
                  status: true,
                  sources: { kw: { type: 'music', actions: ['musicUrl'], qualitys: ['128k'] } }
                });
                """;
    }

    private static String compress(String text) {
        Deflater deflater = new Deflater();
        deflater.setInput(text.getBytes(StandardCharsets.UTF_8));
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        while (!deflater.finished()) {
            int n = deflater.deflate(buffer);
            out.write(buffer, 0, n);
        }
        deflater.end();
        return "gz_" + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static void respond(HttpExchange exchange, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
