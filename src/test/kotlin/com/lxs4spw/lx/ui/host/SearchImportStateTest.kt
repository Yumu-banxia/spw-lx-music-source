package com.lxs4spw.lx.ui.host

import com.lxs4spw.lx.library.PlaylistRecord
import com.lxs4spw.lx.library.PlaylistStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class SearchImportStateTest {
    @TempDir
    lateinit var temp: Path

    @Test
    fun searchImportUsesLastValidTargetOrFallsBackToSearchPlaylist() {
        val options = listOf("搜索歌单" to "search", "自选歌单" to "custom", "新建歌单" to NEW_IMPORT_TARGET)
        val request = ImportTargetRequest(
            tracks = emptyList(),
            source = ImportTargetSource.SEARCH,
            defaultNew = false,
            preferredPlaylistId = "custom",
            suggestedId = "search",
            suggestedName = "LX 音源 · 测试",
            suggestedDescription = "搜索词：测试",
        )
        assertEquals("custom", defaultImportTarget(request, options))
        assertEquals("search", defaultImportTarget(request.copy(preferredPlaylistId = "deleted"), options))
    }

    @Test
    fun platformImportDefaultsToNewPlaylist() {
        val request = ImportTargetRequest(
            tracks = emptyList(),
            source = ImportTargetSource.PLATFORM,
            defaultNew = true,
            preferredPlaylistId = null,
            suggestedId = "platform-id",
            suggestedName = "平台歌单",
            suggestedDescription = "",
        )
        assertEquals(NEW_IMPORT_TARGET, defaultImportTarget(request, listOf("搜索歌单" to "search")))
    }
    @Test
    fun refreshPlaylistsBuildsImportedTrackSet() {
        PlaylistStore.init(temp)
        PlaylistStore.upsertAll(
            listOf(
                PlaylistRecord("search", "搜索歌单", "", listOf("a", "b")),
                PlaylistRecord("custom", "自选歌单", "", listOf("b", "c")),
            ),
        )
        val state = LxUiState()
        state.refreshPlaylists()
        assertEquals(setOf("a", "b", "c"), state.searchImportedIds)
    }
}