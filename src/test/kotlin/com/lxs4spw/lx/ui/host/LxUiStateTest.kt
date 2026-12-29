package com.lxs4spw.lx.ui.host

import com.google.gson.JsonObject
import com.lxs4spw.lx.library.TrackRecord
import com.lxs4spw.lx.host.HostCompatibility
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LxUiStateTest {
    @Test
    fun selectionAndLibraryFiltersWork() {
        val state = LxUiState()
        val remote = TrackRecord(
            "remote-wy-1", "wy", "晴天", "周杰伦", "叶惠美", 269_000,
            "", JsonObject(),
        )
        val downloaded = TrackRecord(
            "local-wy-1", "wy", "晴天 本地版", "周杰伦", "叶惠美", 269_000,
            "", JsonObject(), "C:\\Music\\晴天.flac", "flac",
        )
        state.libraryTracks = listOf(remote, downloaded)

        state.librarySourceFilter = "remote"
        assertEquals(listOf(remote), state.visibleLibraryTracks())

        state.librarySourceFilter = "local"
        assertEquals(listOf(downloaded), state.visibleLibraryTracks())

        state.librarySourceFilter = "all"
        state.libraryFilter = "本地"
        assertEquals(listOf(downloaded), state.visibleLibraryTracks())

        state.selectedLibraryIds = setOf(downloaded.id())
        assertEquals(listOf(downloaded), state.selectedLibraryTracks())

        state.searchResults = listOf(remote)
        state.selectedSearchIds = setOf(remote.id())
        assertEquals(listOf(remote), state.selectedSearchTracks())
    }

    @Test
    fun rowFocusDoesNotChangeSearchSelection() {
        val workspace = LxWorkspace()
        try {
            workspace.session.state.selectedSearchIds = setOf("selected")
            workspace.session.focusSearchTrack("focused")
            assertEquals(setOf("selected"), workspace.session.state.selectedSearchIds)
            assertEquals("focused", workspace.session.state.searchFocusedTrackId)
        } finally {
            workspace.close()
        }
    }

    @Test
    fun pagesExposeExpectedHostNavigation() {
        assertEquals(listOf("音源", "搜索", "歌单", "下载", "曲库"), LxPage.entries.map { it.title })
        HostCompatibility.start("1.20.0-test")
        HostCompatibility.set("ui-entry", "顶部入口", HostCompatibility.CapabilityStatus.AVAILABLE, "正常")
        val workspace = LxWorkspace()
        try {
            assertTrue(!workspace.session.state.active)
            workspace.session.select(LxPage.LIBRARY)
            assertEquals(LxPage.LIBRARY, workspace.session.state.page)
            workspace.mode = WorkspaceHostMode.INLINE
            assertEquals(WorkspaceHostMode.INLINE, workspace.mode)
            workspace.session.state.refreshSource()
            assertTrue(workspace.session.state.hostStatus.contains("1.20.0-test"))
        } finally {
            workspace.close()
        }
    }
}
