package com.lxs4spw.lx.download;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.lxs4spw.lx.core.ConfigStore;
import com.lxs4spw.lx.core.JsonUtil;
import com.lxs4spw.lx.core.DataPaths;
import com.lxs4spw.lx.core.Log;
import com.lxs4spw.lx.library.CatalogPlatforms;
import com.lxs4spw.lx.library.MappingService;
import com.lxs4spw.lx.library.TrackRecord;
import com.lxs4spw.lx.library.TrackStore;
import com.lxs4spw.lx.source.LxSourceEngine;
import com.lxs4spw.lx.source.SourceManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** 下载管理器：LX 音源解析、Range 续传、进度通知和本地曲库映射。 */
public final class DownloadManager {
    private static final String TAG = "download";
    private static final int MAX_REDIRECTS = 5;
    private static final int COPY_BUFFER = 32 * 1024;
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    private static final Map<String, DownloadTask> TASKS = new ConcurrentHashMap<>();
    private static final Map<String, Future<?>> FUTURES = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile ExecutorService executor;
    private static volatile Path downloadDirectory;
    private static volatile boolean closed;
    private static volatile Path persistenceDirectory;
    private static volatile boolean restored;

    private DownloadManager() {}

    @FunctionalInterface
    interface Resolver {
        Resolved resolve(TrackRecord track, String requestedQuality) throws Exception;
    }

    record Resolved(String quality, String url) {}

    static volatile Resolver resolverOverride;
    public interface Listener {
        void onTaskChanged(DownloadTask task);
    }

    public static void setPersistenceDirectory(Path directory) {
        persistenceDirectory = directory == null ? null : directory.toAbsolutePath().normalize();
    }
    public static synchronized void start() {
        closed = false;
        boolean created = false;
        if (executor == null || executor.isShutdown()) {
            int threads = Math.max(1, Math.min(4, ConfigStore.getInt("downloads.json", "concurrency", 3)));
            executor = Executors.newFixedThreadPool(threads, runnable -> {
                Thread t = new Thread(runnable, "spw-lx-download");
                t.setDaemon(true);
                return t;
            });
            created = true;
        }
        if (!created && downloadDirectory != null) {
            if (!restored) {
                restored = true;
                restorePersistedTasks();
            }
            return;
        }
        downloadDirectory = resolveDownloadDirectory();
        if (!restored) {
            restored = true;
            restorePersistedTasks();
        }
    }

    public static Path downloadDirectory() {
        Path current = downloadDirectory;
        if (current == null) {
            current = resolveDownloadDirectory();
            downloadDirectory = current;
        }
        return current;
    }

    public static void setDownloadDirectory(Path directory) {
        if (directory == null) return;
        Path normalized = directory.toAbsolutePath().normalize();
        try { Files.createDirectories(normalized); } catch (Throwable ignored) { }
        downloadDirectory = normalized;
        ConfigStore.setString("downloads.json", "directory", normalized.toString());
    }

    public static List<DownloadTask> enqueue(Collection<TrackRecord> records, String requestedQuality) {
        if (closed) throw new IllegalStateException("下载管理器已关闭");
        start();
        TrackStore.putAll(records);
        String quality = requestedQuality == null || requestedQuality.isBlank()
                ? ConfigStore.getString("downloads.json", "quality", "auto") : requestedQuality;
        List<DownloadTask> created = new ArrayList<>();
        for (TrackRecord track : records) {
            if (track == null || track.id().isBlank()) continue;
            boolean active = TASKS.values().stream().anyMatch(task -> task.trackId().equals(track.id())
                    && (task.status() == DownloadTask.Status.QUEUED || task.status() == DownloadTask.Status.RUNNING)
                    && task.requestedQuality().equals(quality));
            if (active) continue;
            String id = "dl-" + TrackRecord.shortHash(track.id() + "\u0000" + quality + "\u0000" + System.nanoTime());
            DownloadTask task = new DownloadTask(id, track.id(), track.title(), track.artist(), quality);
            TASKS.put(id, task);
            notifyChanged(task);
            created.add(task);
            Future<?> future = executor.submit(() -> runTask(task));
            FUTURES.put(id, future);
        }
        persistState();
        return List.copyOf(created);
    }

    public static List<DownloadTask> snapshot() {
        List<DownloadTask> list = new ArrayList<>(TASKS.values());
        list.sort(Comparator.comparingLong(DownloadTask::createdAt).reversed());
        return List.copyOf(list);
    }

    public static void cancel(String taskId) {
        DownloadTask task = TASKS.get(taskId);
        if (task == null) return;
        DownloadTask.Status status = task.status();
        if (status != DownloadTask.Status.QUEUED && status != DownloadTask.Status.RUNNING) return;
        task.setStatus(DownloadTask.Status.CANCELLED);
        task.setError("已取消");
        task.abort();
        Future<?> future = FUTURES.get(taskId);
        if (future != null) future.cancel(true);
        notifyChanged(task);
        persistState();
    }

    public static void retry(String taskId) {
        DownloadTask old = TASKS.get(taskId);
        if (old == null) return;
        TrackRecord track = TrackStore.get(old.trackId());
        if (track == null) return;
        TASKS.remove(taskId);
        FUTURES.remove(taskId);
        enqueue(List.of(track), old.requestedQuality());
    }

    public static void clearFinished() {
        TASKS.entrySet().removeIf(entry -> {
            DownloadTask.Status status = entry.getValue().status();
            if (status == DownloadTask.Status.COMPLETED || status == DownloadTask.Status.FAILED
                    || status == DownloadTask.Status.CANCELLED) {
                FUTURES.remove(entry.getKey());
                return true;
            }
            return false;
        });
        persistState();
    }

    public static void addListener(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) LISTENERS.add(listener);
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    public static synchronized void shutdown() {
        closed = true;
        persistState();
        for (DownloadTask task : TASKS.values()) {
            if (task.status() == DownloadTask.Status.QUEUED || task.status() == DownloadTask.Status.RUNNING) {
                task.setStatus(DownloadTask.Status.CANCELLED);
                task.abort();
            }
        }
        for (Future<?> future : FUTURES.values()) future.cancel(true);
        FUTURES.clear();
        ExecutorService current = executor;
        executor = null;
        restored = false;
        if (current != null) current.shutdownNow();
    }

    public static void awaitIdle(long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            boolean active = TASKS.values().stream().anyMatch(task -> task.status() == DownloadTask.Status.QUEUED
                    || task.status() == DownloadTask.Status.RUNNING);
            if (!active) return;
            Thread.sleep(50);
        }
    }

    private static void runTask(DownloadTask task) {
        task.setStatus(DownloadTask.Status.RUNNING);
        notifyChanged(task);
        persistState();
        Path part = null;
        try {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("已取消");
            TrackRecord track = TrackStore.get(task.trackId());
            if (track == null) throw new IllegalStateException("曲目映射不存在");
            if ("local".equals(track.platform()) && track.locallyStored() && Files.isRegularFile(Path.of(track.localPath()))) {
                task.setQuality("local");
                task.setFilePath(track.localPath());
                task.setTotal(new FileSize(Path.of(track.localPath())).size());
                task.setDownloaded(task.total());
                complete(task);
                return;
            }
            TrackRecord preexisting = TrackStore.get(track.id());
            if (preexisting != null && preexisting.locallyStored()
                    && ("auto".equals(task.requestedQuality()) || task.requestedQuality().equals(preexisting.downloadedQuality()))) {
                Path existingFile = Path.of(preexisting.localPath());
                if (Files.isRegularFile(existingFile) && Files.size(existingFile) > 0) {
                    task.setQuality(preexisting.downloadedQuality().isBlank() ? "local" : preexisting.downloadedQuality());
                    task.setFilePath(existingFile.toString());
                    task.setTotal(Files.size(existingFile));
                    task.setDownloaded(task.total());
                    complete(task);
                    return;
                }
            }            Resolver resolver = resolverOverride;
            String chosen;
            String resolvedUrl;
            if (resolver != null) {
                Resolved resolved = resolver.resolve(track, task.requestedQuality());
                chosen = resolved.quality();
                resolvedUrl = resolved.url();
            } else {
                LxSourceEngine engine = SourceManager.ensureLoaded();
                chosen = SourceManager.pickQuality(engine, track.oldMusicInfo(), task.requestedQuality());
                if (chosen == null) throw new IllegalStateException("当前音源与曲目没有共同支持的音质");
                resolvedUrl = engine.resolveMusicUrl(track.platform(), chosen, track.oldMusicInfo());
            }
            task.setQuality(chosen);
            TrackRecord latest = TrackStore.get(track.id());
            if (latest != null && latest.locallyStored() && chosen.equals(latest.downloadedQuality())) {
                Path existing = Path.of(latest.localPath());
                if (Files.isRegularFile(existing) && Files.size(existing) > 0) {
                    task.setFilePath(existing.toString());
                    task.setTotal(Files.size(existing));
                    task.setDownloaded(task.total());
                    complete(task);
                    return;
                }
            }
            String url = resolvedUrl;
            Path dir = downloadDirectory();
            Files.createDirectories(dir);
            part = dir.resolve(track.id() + "-" + TrackRecord.shortHash(chosen) + ".part");
            long existing = Files.isRegularFile(part) ? Files.size(part) : 0L;
            HttpURLConnection connection = openFollowingRedirects(URI.create(url), existing > 0 ? "bytes=" + existing + "-" : null);
            task.setActiveConnection(connection);
            int status = connection.getResponseCode();
            if (existing > 0 && status == 416) {
                connection.disconnect();
                Files.deleteIfExists(part);
                existing = 0L;
                connection = openFollowingRedirects(URI.create(url), null);
                task.setActiveConnection(connection);
                status = connection.getResponseCode();
            }
            if (status != 200 && status != 206) throw new IOException("上游返回 HTTP " + status);
            boolean append = existing > 0 && status == 206;
            if (!append) {
                existing = 0L;
                Files.deleteIfExists(part);
            }
            String contentType = connection.getContentType();
            long total = parseTotal(connection, existing);
            task.setTotal(total);
            task.setDownloaded(existing);
            notifyChanged(task);
            long downloaded = existing;
            try (InputStream in = connection.getInputStream();
                 OutputStream out = Files.newOutputStream(part, append ? StandardOpenOption.APPEND : StandardOpenOption.CREATE)) {
                byte[] buffer = new byte[COPY_BUFFER];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException("已取消");
                    out.write(buffer, 0, n);
                    downloaded += n;
                    if (downloaded > 2L * 1024 * 1024 * 1024) throw new IOException("文件超过 2 GB 上限");
                    task.setDownloaded(downloaded);
                    if (task.total() <= 0) task.setTotal(downloaded);
                    notifyChanged(task);
                }
            } finally {
                task.setActiveConnection(null);
                connection.disconnect();
            }
            if (downloaded <= 0 || !Files.isRegularFile(part)) throw new IOException("下载结果为空");
            String extension = detectExtension(part, contentType, URI.create(url).getPath());
            String base = renderDownloadFileName(track, chosen);
            Path finalFile = uniqueFinalFile(dir, base, extension, track.id());
            try {
                Files.move(part, finalFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Throwable atomicFailed) {
                Files.move(part, finalFile, StandardCopyOption.REPLACE_EXISTING);
            }
            part = null;
            if (resolverOverride == null) MetadataService.enrich(track, finalFile);
            TrackStore.updateLocalPath(track.id(), finalFile, chosen);
            MappingService.requestSync();
            task.setFilePath(finalFile.toString());
            task.setTotal(Files.size(finalFile));
            task.setDownloaded(task.total());
            complete(task);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            task.setStatus(DownloadTask.Status.CANCELLED);
            task.setError("已取消");
            notifyChanged(task);
            persistState();
        } catch (Throwable t) {
            if (task.status() == DownloadTask.Status.CANCELLED) {
                task.setError("已取消");
            } else {
                task.setStatus(DownloadTask.Status.FAILED);
                task.setError(brief(t));
                Log.w(TAG, "下载失败 " + task.title() + "：" + task.error());
            }
            notifyChanged(task);
            persistState();
        }
    }

    private static void complete(DownloadTask task) {
        task.setStatus(DownloadTask.Status.COMPLETED);
        task.setError("");
        notifyChanged(task);
        persistState();
    }

    private static HttpURLConnection openFollowingRedirects(URI initial, String range) throws Exception {
        URI current = initial;
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            String scheme = current.getScheme() == null ? "" : current.getScheme().toLowerCase(Locale.ROOT);
            if (!(scheme.equals("http") || scheme.equals("https")) || current.getHost() == null
                    || current.getUserInfo() != null) {
                throw new IOException("上游音频地址不受支持");
            }
            HttpURLConnection connection = (HttpURLConnection) current.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(30_000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
            connection.setRequestProperty("Accept", "*/*");
            connection.setRequestProperty("Accept-Encoding", "identity");
            if (range != null && !range.isBlank()) connection.setRequestProperty("Range", range);
            int status = connection.getResponseCode();
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.isBlank()) throw new IOException("重定向缺少目标");
                current = current.resolve(location);
                continue;
            }
            return connection;
        }
        throw new IOException("重定向次数过多");
    }

    private static long parseTotal(HttpURLConnection connection, long existing) {
        String contentRange = connection.getHeaderField("Content-Range");
        if (contentRange != null) {
            int slash = contentRange.lastIndexOf('/');
            if (slash >= 0) {
                try { return Long.parseLong(contentRange.substring(slash + 1).trim()); } catch (Throwable ignored) { }
            }
        }
        long length = connection.getContentLengthLong();
        return length >= 0 ? existing + length : -1L;
    }

    private static String detectExtension(Path file, String contentType, String urlPath) {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] head = in.readNBytes(16);
            if (head.length >= 4 && head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C') return "flac";
            if (head.length >= 4 && head[0] == 'O' && head[1] == 'g' && head[2] == 'g' && head[3] == 'S') return "ogg";
            if (head.length >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                    && head[8] == 'W' && head[9] == 'A' && head[10] == 'V' && head[11] == 'E') return "wav";
            if (head.length >= 8 && head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p') return "m4a";
            if (head.length >= 3 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') return "mp3";
            if (head.length >= 2 && (head[0] & 0xff) == 0xff && (head[1] & 0xe0) == 0xe0) return "mp3";
        } catch (Throwable ignored) { }
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (type.contains("flac")) return "flac";
        if (type.contains("mpeg") || type.contains("mp3")) return "mp3";
        if (type.contains("mp4") || type.contains("m4a")) return "m4a";
        if (type.contains("ogg")) return "ogg";
        if (type.contains("wav")) return "wav";
        if (urlPath != null) {
            int dot = urlPath.lastIndexOf('.');
            if (dot >= 0 && dot + 1 < urlPath.length()) {
                String ext = urlPath.substring(dot + 1).replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
                if (List.of("flac", "mp3", "m4a", "ogg", "wav").contains(ext)) return ext;
            }
        }
        return "audio";
    }

    private static Path uniqueFinalFile(Path dir, String base, String extension, String trackId) {
        Path candidate = dir.resolve(base + "." + extension).toAbsolutePath().normalize();
        for (TrackRecord existing : TrackStore.snapshot()) {
            if (existing.id().equals(trackId) || existing.localPath().isBlank()) continue;
            try {
                if (candidate.equals(Path.of(existing.localPath()).toAbsolutePath().normalize())) {
                    return dir.resolve(base + " [" + trackId.substring(0, Math.min(6, trackId.length())) + "]." + extension)
                            .toAbsolutePath().normalize();
                }
            } catch (Throwable ignored) { }
        }
        return candidate;
    }
    static String renderDownloadFileName(TrackRecord track, String chosenQuality) {
        String pattern = ConfigStore.getString("downloads.json", "fileNamePattern", "{artist} - {title}");
        return renderDownloadFileName(track, chosenQuality, pattern);
    }

    static String renderDownloadFileName(TrackRecord track, String chosenQuality, String pattern) {
        String template = pattern == null || pattern.isBlank() ? "{artist} - {title}" : pattern.trim();
        String artist = track == null || track.artist().isBlank() ? "未知艺术家" : track.artist();
        String title = track == null || track.title().isBlank() ? "未知曲目" : track.title();
        String album = track == null || track.album().isBlank() ? "未知专辑" : track.album();
        String quality = chosenQuality == null ? "" : chosenQuality.trim();
        String platformCode = track == null ? "" : track.platform();
        String platformName = CatalogPlatforms.displayName(platformCode);
        String rendered = template
                .replace("{artist}", artist)
                .replace("{title}", title)
                .replace("{album}", album)
                .replace("{quality}", quality)
                .replace("{platform}", platformName)
                .replace("{source}", platformCode);
        rendered = rendered.replaceAll("\\s+", " ").trim();
        if (rendered.isBlank()) rendered = artist + " - " + title;
        return sanitizeFileName(rendered);
    }
    private static String sanitizeFileName(String value) {
        String name = value == null ? "未知曲目" : value;
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("\\s+", " ").trim();
        while (name.endsWith(".")) name = name.substring(0, name.length() - 1);
        if (name.isEmpty()) name = "未知曲目";
        return name.length() <= 120 ? name : name.substring(0, 120).trim();
    }

    static synchronized void resetForTests() {
        for (DownloadTask task : TASKS.values()) task.abort();
        for (Future<?> future : FUTURES.values()) future.cancel(true);
        FUTURES.clear();
        TASKS.clear();
        ExecutorService current = executor;
        executor = null;
        if (current != null) current.shutdownNow();
        restored = false;
        closed = false;
        persistenceDirectory = null;
        resolverOverride = null;
    }
    private static synchronized void persistState() {
        Path dir = persistenceDirectory;
        if (dir == null) return;
        try {
            Files.createDirectories(dir);
            JsonObject root = new JsonObject();
            root.addProperty("version", 1);
            JsonArray array = new JsonArray();
            List<DownloadTask> tasks = snapshot();
            int limit = Math.min(tasks.size(), 100);
            for (int i = 0; i < limit; i++) {
                DownloadTask task = tasks.get(i);
                JsonObject o = new JsonObject();
                o.addProperty("id", task.id());
                o.addProperty("trackId", task.trackId());
                o.addProperty("title", task.title());
                o.addProperty("artist", task.artist());
                o.addProperty("requestedQuality", task.requestedQuality());
                o.addProperty("status", task.status().name());
                o.addProperty("quality", task.quality());
                o.addProperty("downloaded", task.downloaded());
                o.addProperty("total", task.total());
                o.addProperty("filePath", task.filePath());
                o.addProperty("error", task.error());
                o.addProperty("createdAt", task.createdAt());
                array.add(o);
            }
            root.add("tasks", array);
            Path file = dir.resolve("download-tasks.json");
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, JsonUtil.pretty(root), StandardCharsets.UTF_8);
            try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (Throwable ignored) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
        } catch (Throwable t) {
            Log.d(TAG, "保存下载队列失败：" + t);
        }
    }

    private static void restorePersistedTasks() {
        Path dir = persistenceDirectory;
        if (dir == null) return;
        Path file = dir.resolve("download-tasks.json");
        if (!Files.isRegularFile(file)) return;
        try {
            JsonObject root = JsonUtil.object(Files.readString(file, StandardCharsets.UTF_8));
            JsonArray array = JsonUtil.arr(root, "tasks");
            if (array == null) return;
            List<DownloadTask> restoredTasks = new ArrayList<>();
            for (var element : array) {
                if (!element.isJsonObject()) continue;
                JsonObject o = element.getAsJsonObject();
                String trackId = JsonUtil.str(o, "trackId");
                if (trackId.isBlank() || TrackStore.get(trackId) == null) continue;
                DownloadTask task = new DownloadTask(JsonUtil.str(o, "id"), trackId, JsonUtil.str(o, "title"),
                        JsonUtil.str(o, "artist"), JsonUtil.str(o, "requestedQuality"));
                task.setQuality(JsonUtil.str(o, "quality"));
                task.setDownloaded(JsonUtil.num(o, "downloaded"));
                task.setTotal(JsonUtil.num(o, "total", -1L));
                task.setFilePath(JsonUtil.str(o, "filePath"));
                task.setError(JsonUtil.str(o, "error"));
                DownloadTask.Status saved;
                try { saved = DownloadTask.Status.valueOf(JsonUtil.str(o, "status")); }
                catch (Throwable ignored) { saved = DownloadTask.Status.FAILED; }
                if (saved == DownloadTask.Status.RUNNING || saved == DownloadTask.Status.QUEUED) {
                    task.setStatus(DownloadTask.Status.QUEUED);
                    restoredTasks.add(task);
                } else {
                    task.setStatus(saved);
                }
                TASKS.put(task.id(), task);
            }
            for (DownloadTask task : restoredTasks) {
                Future<?> future = executor.submit(() -> runTask(task));
                FUTURES.put(task.id(), future);
            }
            if (!restoredTasks.isEmpty()) Log.i(TAG, "已恢复 " + restoredTasks.size() + " 个未完成下载任务");
        } catch (Throwable t) {
            Log.w(TAG, "恢复下载队列失败：" + t);
        }
    }
    private static Path resolveDownloadDirectory() {
        String configured = ConfigStore.getString("downloads.json", "directory", "").trim();
        if (configured.isEmpty()) return DataPaths.defaultDownloadDirectory();
        configured = configured.replace("%USERPROFILE%", System.getProperty("user.home", ""))
                .replace("%APPDATA%", System.getenv("APPDATA") == null ? "" : System.getenv("APPDATA"));
        try { return Path.of(configured).toAbsolutePath().normalize(); }
        catch (Throwable ignored) { return DataPaths.defaultDownloadDirectory(); }
    }

    private static void notifyChanged(DownloadTask task) {
        for (Listener listener : LISTENERS) {
            try { listener.onTaskChanged(task); } catch (Throwable ignored) { }
        }
    }

    private static String brief(Throwable t) {
        if (t == null) return "未知错误";
        String message = t.getMessage();
        String text = t.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : "：" + message);
        return text.length() <= 200 ? text : text.substring(0, 200) + "…";
    }

    private record FileSize(Path path) {
        long size() { try { return Files.size(path); } catch (Throwable ignored) { return 0L; } }
    }
}
