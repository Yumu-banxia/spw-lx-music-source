package com.lxs4spw.lx.host;

import java.lang.reflect.InvocationTargetException;
import java.time.Instant;
import java.util.EnumMap;
import java.util.OptionalInt;
import java.util.StringJoiner;

import static com.lxs4spw.lx.host.CoverDiagnostics.Event.*;

/**
 * 一次启动的封面统计。只保存固定计数、类型名和时间，不持有宿主对象、路径、曲目或异常。
 * 采样不访问数据库、文件或网络。各线程独立上报，复制时只读取内存快照。
 */
public final class CoverDiagnostics {
    public enum Event {
        GETTER("getter 回调"), LOADER("实例"), NO_LOADER("空值"), LOADER_ERROR("读取失败"),
        REGISTERED("Mapper 注册"), REGISTER_ERROR("注册失败"),
        MAP("回调"), MAP_LX("LX"), MAPPED("映射成功"), MAP_ERROR("转换失败"), WRONG_MODEL("模型不符"),
        FETCH("回调"), FETCH_LX("LX"), CREATED("创建成功"), SUBMITTED("已提交"), EMPTY("空图"),
        OTHER_LOADER("非共享实例"), BAD_ARGS("参数异常"), ON_UI("界面线程跳过"),
        NO_FACTORY("缺字节工厂"), NO_METHOD("签名不符"), NO_FETCHER("空取图器"), FETCH_ERROR("取图失败"),
        LEGACY("回调"), LEGACY_LX("LX"), LEGACY_READ("读取"), LEGACY_DATA("已交付"), LEGACY_ERROR("异常"),
        VRI("Vri 成员"), TEXT("文本回退"), PATH_ERROR("提取失败"), OFFLINE("服务未启动"),
        QUEUE("试听 ID"), LIBRARY("曲库 ID"), LOOP("当前回环"), LOCAL("本地映射"),
        INVALID_ID("ID 无效或未登记"), BAD_LOOP("当前回环格式不符"), OTHER_LOOP("其他回环"),
        EXTERNAL("外部地址"), UNMATCHED("本地或其他"), BLANK("空路径"),
        GET("GET"), HEAD("HEAD"), OK("200"), NOT_FOUND("404"), HTTP_ERROR("响应失败"),
        REQUEST("请求"), CACHE("缓存命中"), DOWNLOADED("下载成功"), UNKNOWN("无记录"),
        NO_URL("无地址"), RESOLVE_ERROR("解析失败"), CACHE_ERROR("读缓存失败"),
        DOWNLOAD_ERROR("下载失败"), INVALID_IMAGE("非图片"), SAVE_ERROR("写缓存失败"),
        SCHEDULED("排队"), PUBLISHED("写入"), REUSED("复用"), CANCELLED("取消"),
        NO_BYTES("空图"), READ_ERROR("取图失败"), DECODE_ERROR("解码失败"), WRITE_ERROR("写入失败"),
        POLL_ERROR("轮询失败");

        final String label;
        Event(String label) { this.label = label; }
    }

    private final long[] counts = new long[Event.values().length];
    private final EnumMap<Event, String> failures = new EnumMap<>(Event.class);
    private String calibration = "尚未执行";
    private String repair = "尚未执行";
    private String legacy = "未尝试";
    private String getter = "未尝试";
    private String factory = "未尝试";
    private String loaderType = "未观察到";
    private String expectedModel = "未知";
    private String mapperTable = "未注册";
    private String mapperModel = "未观察到";
    private String factoryModel = "未观察到";
    private String factoryLoader = "未观察到";
    private int lastDownloadStatus;
    private long lastRowAt;

    CoverDiagnostics() {}

    public synchronized void count(Event event) {
        counts[event.ordinal()]++;
    }

    public synchronized void failure(Event event, Throwable error) {
        count(event);
        failures.put(event, errorType(error));
    }

    static String errorType(Throwable error) {
        if (error instanceof InvocationTargetException && error.getCause() != null) error = error.getCause();
        return error.getClass().getName();
    }

    synchronized void legacyRegistration(Throwable error) {
        legacy = error == null ? "已注册" : errorType(error);
    }

    synchronized void getterRegistration(Throwable error) {
        getter = error == null ? "已注册" : errorType(error);
    }

    synchronized void factoryRegistration(Throwable error) {
        factory = error == null ? "已注册" : errorType(error);
    }

    synchronized void loader(Object instance, Class<?> model) {
        count(LOADER);
        loaderType = instance.getClass().getName();
        expectedModel = model.getName();
        mapperTable = "未注册";
    }

    synchronized void mapperTable(Class<?> owner, String field, int size) {
        count(REGISTERED);
        mapperTable = owner.getName() + "." + field + "，注册后共 " + size + " 项";
    }

    synchronized void row(Event entry, Object model, Object loader) {
        count(entry);
        lastRowAt = System.currentTimeMillis();
        String type = model == null ? "null" : model.getClass().getName();
        if (entry == MAP) mapperModel = type;
        if (entry == FETCH) {
            factoryModel = type;
            factoryLoader = loader == null ? "null" : loader.getClass().getName();
        }
    }

    void path(String path, String base, boolean matched) {
        if (path == null || path.isBlank()) count(BLANK);
        else if (path.startsWith("lx:")) count(matched ? QUEUE : INVALID_ID);
        else if (path.startsWith("lx-")) count(matched ? LIBRARY : INVALID_ID);
        else if (base != null && path.startsWith(base + "/")) count(matched ? LOOP : BAD_LOOP);
        else if (path.startsWith("http://127.0.0.1:")) count(OTHER_LOOP);
        else if (path.startsWith("http:") || path.startsWith("https:")) count(EXTERNAL);
        else count(matched ? LOCAL : UNMATCHED);
    }

    public synchronized void downloadStatus(int status) {
        lastDownloadStatus = status;
    }

    public synchronized void calibration(OptionalInt tracks, int expectedTracks, OptionalInt playlists, int expectedPlaylists) {
        calibration = "宿主/插件 曲目=" + (tracks.isPresent() ? tracks.getAsInt() : "读取失败") + "/" + expectedTracks
                + "，歌单=" + (playlists.isPresent() ? playlists.getAsInt() : "读取失败") + "/" + expectedPlaylists;
    }

    public synchronized void repaired(int rows, int albums, int artists) {
        repair = "曲目版本升级=" + rows + "，专辑=" + albums + "，艺术家=" + artists;
    }

    public synchronized void repairSkipped(boolean databaseAvailable) {
        repair = databaseAvailable ? "已跳过，回环服务不可用" : "已跳过，宿主曲库不可用";
    }

    public synchronized void repairFailed(Throwable error) {
        repair = error == null ? "宿主连接不可用" : "执行失败，" + errorType(error);
    }

    public synchronized void calibrationFailed(Throwable error) {
        calibration = "执行失败，" + errorType(error);
    }

    private String stats(Event... events) {
        var out = new StringJoiner("，");
        for (Event event : events) {
            String error = failures.get(event);
            out.add(event.label + "=" + counts[event.ordinal()] + (error == null ? "" : "（最近 " + error + "）"));
        }
        return out.toString();
    }

    private boolean seen(Event event) {
        return counts[event.ordinal()] > 0;
    }

    private String rowSummary() {
        if (seen(SUBMITTED) || seen(LEGACY_DATA)) return "已交付过图片数据，最终解码和显示由宿主完成";
        if (seen(MAPPED)) {
            if (!seen(GET)) return "已映射地址，尚未收到回环封面 GET";
            return "已映射地址，回环请求也可能来自专辑或播放器，需结合返回状态和画面核对";
        }
        if (seen(MAP_LX) || seen(FETCH_LX) || seen(LEGACY_LX)) return "已识别 LX，尚未映射地址或交付图片";
        if (lastRowAt != 0) return "已收到请求，尚未识别 LX，请核对模型解析与未匹配统计";
        return "尚未收到行请求，请打开含 LX 映射的曲库或歌单并滚动后再复制";
    }

    synchronized String report() {
        return "封面诊断（本次启动累计）"
                + "\n列表进度：" + rowSummary()
                + "\n启动校准：" + calibration
                + "\n封面修复：" + repair
                + "\n行封面入口：1.20 Factory=" + legacy + "，1.21 getter=" + getter + "，取图工厂=" + factory
                + "\n加载器：" + stats(GETTER, LOADER, NO_LOADER, LOADER_ERROR, REGISTERED, REGISTER_ERROR)
                + "，当前=" + loaderType + "，目标模型=" + expectedModel
                + "\nMapper 注册表：" + mapperTable
                + "\n最近行请求：" + (lastRowAt == 0 ? "尚未收到" : Instant.ofEpochMilli(lastRowAt))
                + "\nMapper：" + stats(MAP, MAP_LX, MAPPED, MAP_ERROR, WRONG_MODEL) + "，最近模型=" + mapperModel
                + "\n取图工厂：" + stats(FETCH, FETCH_LX, CREATED, SUBMITTED, EMPTY, OTHER_LOADER)
                + "，最近模型=" + factoryModel + "，加载器=" + factoryLoader
                + "\n工厂回退：" + stats(BAD_ARGS, ON_UI, NO_FACTORY, NO_METHOD, NO_FETCHER, FETCH_ERROR)
                + "\n1.20 Factory：" + stats(LEGACY, LEGACY_LX, LEGACY_READ, LEGACY_DATA, LEGACY_ERROR)
                + "\n模型解析：" + stats(VRI, TEXT, PATH_ERROR, OFFLINE)
                + "\n路径匹配：" + stats(QUEUE, LIBRARY, LOOP, LOCAL)
                + "\n未匹配：" + stats(INVALID_ID, BAD_LOOP, OTHER_LOOP, EXTERNAL, UNMATCHED, BLANK)
                + "\n回环 /cover/：" + stats(GET, HEAD, OK, NOT_FOUND, HTTP_ERROR)
                + "\n封面服务：" + stats(REQUEST, CACHE, DOWNLOADED, UNKNOWN, NO_URL)
                + "，最近下载 HTTP=" + (lastDownloadStatus == 0 ? "无" : lastDownloadStatus)
                + "\n取图异常：" + stats(RESOLVE_ERROR, CACHE_ERROR, DOWNLOAD_ERROR, INVALID_IMAGE, SAVE_ERROR)
                + "\n播放器位图：" + stats(SCHEDULED, PUBLISHED, REUSED, CANCELLED, NO_BYTES, READ_ERROR,
                        DECODE_ERROR, WRITE_ERROR, POLL_ERROR);
    }
}
