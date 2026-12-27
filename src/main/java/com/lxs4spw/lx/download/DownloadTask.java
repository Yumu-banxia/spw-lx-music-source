package com.lxs4spw.lx.download;

/** 下载任务当前状态。 */
public final class DownloadTask {
    public enum Status { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }

    private final String id;
    private final String trackId;
    private final String title;
    private final String artist;
    private final String requestedQuality;
    private final long createdAt;
    private volatile Status status = Status.QUEUED;
    private volatile String quality = "";
    private volatile long downloaded;
    private volatile long total = -1L;
    private volatile String filePath = "";
    private volatile String error = "";
    private volatile java.net.HttpURLConnection activeConnection;

    public DownloadTask(String id, String trackId, String title, String artist, String quality) {
        this.id = id;
        this.trackId = trackId;
        this.title = title == null ? "" : title;
        this.artist = artist == null ? "" : artist;
        this.requestedQuality = quality == null ? "auto" : quality;
        this.quality = requestedQuality;
        this.createdAt = System.currentTimeMillis();
    }

    public String id() { return id; }
    public String trackId() { return trackId; }
    public String title() { return title; }
    public String artist() { return artist; }
    public String requestedQuality() { return requestedQuality; }
    public long createdAt() { return createdAt; }
    public Status status() { return status; }
    public String quality() { return quality; }
    public long downloaded() { return downloaded; }
    public long total() { return total; }
    public String filePath() { return filePath; }
    public String error() { return error; }

    public double progress() {
        if (status == Status.COMPLETED) return 1.0;
        if (total <= 0) return -1.0;
        return Math.max(0.0, Math.min(1.0, (double) downloaded / (double) total));
    }

    void setQuality(String value) { this.quality = value == null ? "" : value; }
    void setStatus(Status value) { this.status = value; }
    void setDownloaded(long value) { this.downloaded = Math.max(0L, value); }
    void setTotal(long value) { this.total = value; }
    void setFilePath(String value) { this.filePath = value == null ? "" : value; }
    void setError(String value) { this.error = value == null ? "" : value; }
    void setActiveConnection(java.net.HttpURLConnection value) { this.activeConnection = value; }

    void abort() {
        java.net.HttpURLConnection connection = activeConnection;
        activeConnection = null;
        if (connection != null) try { connection.disconnect(); } catch (Throwable ignored) { }
    }
}
