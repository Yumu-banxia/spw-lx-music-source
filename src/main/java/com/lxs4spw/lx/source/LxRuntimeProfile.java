package com.lxs4spw.lx.source;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.JsonUtil;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** LX Music 用户音源协议基线与可观察桌面特征配置。 */
public final class LxRuntimeProfile {
    private static final String RESOURCE = "/lx-runtime-profile.json";
    private final JsonObject root;

    private LxRuntimeProfile(JsonObject root) {
        this.root = root;
    }

    public static LxRuntimeProfile loadDefault() {
        try (InputStream in = LxRuntimeProfile.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("缺少运行配置：" + RESOURCE);
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            JsonObject root = JsonUtil.object(json);
            LxRuntimeProfile profile = new LxRuntimeProfile(root);
            profile.validate();
            return profile;
        } catch (Throwable t) {
            throw new IllegalStateException("载入 LX 运行配置失败：" + t.getMessage(), t);
        }
    }

    public JsonObject json() {
        return root.deepCopy();
    }

    public String protocolVersion() { return JsonUtil.str(root, "protocolVersion"); }
    public String latestStable() { return JsonUtil.str(root, "latestStable"); }
    public String previousStable() { return JsonUtil.str(root, "previousStable"); }
    public String checkedAt() { return JsonUtil.str(root, "checkedAt"); }
    public String nextAuditDue() { return JsonUtil.str(root, "nextAuditDue"); }

    public boolean auditDue() {
        try {
            return Instant.now().isAfter(Instant.parse(nextAuditDue()));
        } catch (Throwable ignored) {
            return true;
        }
    }

    public List<String> unsupportedFields() {
        JsonArray array = JsonUtil.arr(root, "unknownFields");
        List<String> out = new ArrayList<>();
        if (array != null) {
            for (var item : array) if (item.isJsonPrimitive()) out.add(item.getAsString());
        }
        return List.copyOf(out);
    }

    public int parityCount(String category) {
        JsonObject parity = JsonUtil.obj(root, "parityClasses");
        JsonArray array = JsonUtil.arr(parity, category);
        return array == null ? 0 : array.size();
    }

    public String summary() {
        return latestStable() + " / " + previousStable()
                + "；协议 " + protocolVersion()
                + "；Electron " + JsonUtil.str(root, "electron")
                + "；最近审计 " + checkedAt()
                + (auditDue() ? "；已超过计划审计日期" : "");
    }

    private void validate() {
        require("schemaVersion");
        require("upstream");
        require("latestStable");
        require("previousStable");
        require("latestCommit");
        require("protocolVersion");
        require("environment");
        require("eventNames");
        require("supportedSources");
        require("sourceRules");
        require("request");
        require("limits");
        require("navigator");
        require("parityClasses");
        JsonObject events = JsonUtil.obj(root, "eventNames");
        for (String event : List.of("request", "inited", "updateAlert")) {
            if (JsonUtil.str(events, event).isBlank()) throw new IllegalArgumentException("缺少事件：" + event);
        }
        JsonObject rules = JsonUtil.obj(root, "sourceRules");
        for (String source : List.of("kw", "kg", "tx", "wy", "mg", "local")) {
            JsonObject rule = JsonUtil.obj(rules, source);
            if (rule == null || JsonUtil.arr(rule, "actions") == null) {
                throw new IllegalArgumentException("缺少音源规则：" + source);
            }
        }
        JsonObject navigator = JsonUtil.obj(root, "navigator");
        if (JsonUtil.str(navigator, "userAgent").isBlank()) {
            throw new IllegalArgumentException("缺少 Navigator User-Agent");
        }
    }

    private void require(String key) {
        if (!root.has(key) || root.get(key).isJsonNull()) {
            throw new IllegalArgumentException("运行配置缺少字段：" + key);
        }
    }
}
