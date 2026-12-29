package com.lxs4spw.lx.library;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 计算可用的导入目标，并把新曲目追加到目标歌单。 */
public final class ImportTargetPlanner {
    private ImportTargetPlanner() {}

    /** 只返回尚能追加至少一首歌曲的现有歌单。 */
    public static List<PlaylistRecord> compatibleTargets(
            List<PlaylistRecord> playlists, List<String> trackIds) {
        Set<String> incoming = cleanIds(trackIds);
        if (incoming.isEmpty()) return List.of();
        List<PlaylistRecord> out = new ArrayList<>();
        for (PlaylistRecord playlist : playlists == null ? List.<PlaylistRecord>of() : playlists) {
            if (playlist == null) continue;
            boolean containsAll = playlist.trackIds().containsAll(incoming);
            if (!containsAll) out.add(playlist);
        }
        return List.copyOf(out);
    }

    /**
     * 解析目标并返回可直接写入 PlaylistStore 的歌单。
     * 新建名称与现有歌单同名时合并到现有歌单，否则创建 suggestedId 对应的新歌单。
     */
    public static PlaylistRecord resolve(
            List<PlaylistRecord> playlists,
            String targetId,
            boolean createNew,
            String suggestedId,
            String suggestedName,
            String description,
            List<String> trackIds) {
        List<PlaylistRecord> safe = playlists == null ? List.of() : playlists;
        PlaylistRecord destination;
        if (createNew) {
            String name = requireName(suggestedName);
            destination = findByName(safe, name);
            if (destination == null) {
                destination = new PlaylistRecord(newPlaylistId(suggestedId, name), name, description, List.of());
            }
        } else {
            String id = requireId(targetId);
            destination = safe.stream().filter(item -> id.equals(item.id())).findFirst().orElse(null);
            if (destination == null) {
                destination = new PlaylistRecord(id, requireName(suggestedName), description, List.of());
            }
        }

        List<String> merged = new ArrayList<>(destination.trackIds());
        for (String id : cleanIds(trackIds)) {
            if (!merged.contains(id)) merged.add(id);
        }
        return destination.withTrackIds(merged);
    }

    private static PlaylistRecord findByName(List<PlaylistRecord> playlists, String name) {
        String normalized = name.trim().toLowerCase(Locale.ROOT);
        return playlists.stream()
                .filter(item -> item.name().trim().toLowerCase(Locale.ROOT).equals(normalized))
                .findFirst()
                .orElse(null);
    }

    private static Set<String> cleanIds(List<String> ids) {
        Set<String> clean = new LinkedHashSet<>();
        if (ids != null) {
            for (String id : ids) {
                if (id != null && !id.isBlank()) clean.add(id.trim());
            }
        }
        return clean;
    }

    private static String newPlaylistId(String sourceSeed, String name) {
        String seed = sourceSeed == null || sourceSeed.isBlank() ? "search" : sourceSeed.trim();
        return "import-" + TrackRecord.shortHash(seed + "\u0000" + name.trim().toLowerCase(Locale.ROOT));
    }

    private static String requireId(String value) {
        String id = value == null ? "" : value.trim();
        if (id.isEmpty()) throw new IllegalArgumentException("歌单标识为空");
        return id;
    }

    private static String requireName(String value) {
        String name = value == null ? "" : value.trim();
        if (name.isEmpty()) throw new IllegalArgumentException("歌单名称不能为空");
        return name;
    }
}