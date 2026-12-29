package com.lxs4spw.lx.library;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImportTargetPlannerTest {
    @Test
    void compatibleTargetsKeepPlaylistsThatCanGainTracks() {
        PlaylistRecord complete = new PlaylistRecord("complete", "完整冲突", "", List.of("a", "b"));
        PlaylistRecord partial = new PlaylistRecord("partial", "部分冲突", "", List.of("a"));
        PlaylistRecord empty = new PlaylistRecord("empty", "未包含", "", List.of());

        List<PlaylistRecord> targets = ImportTargetPlanner.compatibleTargets(
                List.of(complete, partial, empty), List.of("a", "b"));

        assertEquals(List.of("partial", "empty"), targets.stream().map(PlaylistRecord::id).toList());
    }

    @Test
    void resolvesExistingTargetAndAppendsWithoutDuplicates() {
        PlaylistRecord existing = new PlaylistRecord("existing", "已有歌单", "说明", List.of("a", "b"));

        PlaylistRecord merged = ImportTargetPlanner.resolve(
                List.of(existing), "existing", false, "search", "新歌单", "搜索词：测试",
                List.of("b", "c", "s", "c"));

        assertEquals("existing", merged.id());
        assertEquals("已有歌单", merged.name());
        assertEquals(List.of("a", "b", "c", "s"), merged.trackIds());
    }

    @Test
    void newTargetMergesIntoPlaylistWithSameName() {
        PlaylistRecord sameName = new PlaylistRecord("old", "  周杰伦 ", "", List.of("a"));

        PlaylistRecord merged = ImportTargetPlanner.resolve(
                List.of(sameName), "ignored", true, "import-new", "周杰伦", "新建说明",
                List.of("a", "b"));

        assertEquals("old", merged.id());
        assertEquals(List.of("a", "b"), merged.trackIds());
        assertFalse(merged.description().contains("新建说明"));
    }

    @Test
    void differentNewNamesUseDifferentPlaylistIdentities() {
        PlaylistRecord first = ImportTargetPlanner.resolve(
                List.of(), "ignored", true, "platform-seed", "名称一", "",
                List.of("a"));
        PlaylistRecord second = ImportTargetPlanner.resolve(
                List.of(), "ignored", true, "platform-seed", "名称二", "",
                List.of("b"));

        assertFalse(first.id().equals(second.id()));
        assertEquals(List.of("a"), first.trackIds());
        assertEquals(List.of("b"), second.trackIds());
    }
    @Test
    void newTargetUsesSuggestedIdentityWhenNameIsUnique() {
        PlaylistRecord merged = ImportTargetPlanner.resolve(
                List.of(), "ignored", true, "import-new", "新歌单", "新建说明",
                List.of("a", "b", "a"));

        assertTrue(merged.id().startsWith("import-"));
        assertEquals("新歌单", merged.name());
        assertEquals(List.of("a", "b"), merged.trackIds());
        assertTrue(merged.description().contains("新建说明"));
    }
}