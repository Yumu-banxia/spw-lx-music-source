package com.lxs4spw.lx.ui.host

import com.lxs4spw.lx.download.DownloadTask
import com.lxs4spw.lx.library.PlaylistRecord
import com.lxs4spw.lx.library.TrackRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LxSelectionStateTest {
    @Test
    fun rangeSelectionWorksForwardAndBackward() {
        val ids = listOf("a", "b", "c", "d", "e")
        assertEquals(setOf("b", "c", "d"), ids.rangeSelection(1, 3))
        assertEquals(setOf("b", "c", "d"), ids.rangeSelection(3, 1))
        assertEquals(listOf("a", "b").toSet(), ids.rangeSelection(-8, 1))
        assertEquals(listOf("d", "e").toSet(), ids.rangeSelection(3, 99))
    }

    @Test
    fun searchAndDownloadSelectionActionsCoverAllItems() {
        val workspace = LxWorkspace()
        try {
            val state = workspace.session.state
            state.searchResults = listOf(track("search-1"), track("search-2"))
            workspace.session.selectAllSearch()
            assertEquals(setOf("search-1", "search-2"), state.selectedSearchIds)
            workspace.session.clearSearchSelection()
            assertEquals(emptySet<String>(), state.selectedSearchIds)

            state.downloads = listOf(
                downloadView("download-1"),
                downloadView("download-2"),
            )
            workspace.session.selectAllDownloads()
            assertEquals(setOf("download-1", "download-2"), state.selectedDownloadIds)
            workspace.session.clearDownloadSelection()
            assertEquals(emptySet<String>(), state.selectedDownloadIds)
        } finally {
            workspace.close()
        }
    }

    @Test
    fun librarySelectionUsesVisibleFilteredTracks() {
        val workspace = LxWorkspace()
        try {
            val state = workspace.session.state
            state.libraryTracks = listOf(track("remote-1"), track("remote-2"))
            state.librarySourceFilter = "remote"
            state.libraryFilter = "remote-2"
            workspace.session.selectVisibleLibrary()
            assertEquals(setOf("remote-2"), state.selectedLibraryIds)
            workspace.session.clearLibrarySelection()
            assertEquals(emptySet<String>(), state.selectedLibraryIds)

            state.playlists = listOf(
                PlaylistRecord("one", "歌单一", "", listOf()),
                PlaylistRecord("two", "歌单二", "", listOf()),
            )
            workspace.session.selectVisiblePlaylists()
            assertEquals(setOf("one", "two"), state.selectedPlaylistIds)
            workspace.session.clearPlaylistSelection()
            assertEquals(emptySet<String>(), state.selectedPlaylistIds)
        } finally {
            workspace.close()
        }
    }

    private fun track(id: String): TrackRecord = TrackRecord(
        id, "wy", "曲目 $id", "歌手", "专辑", 180_000,
        "", com.google.gson.JsonObject(),
    )

    private fun downloadView(id: String): DownloadView = DownloadView(
        id = id,
        title = "任务 $id",
        artist = "歌手",
        quality = "320k",
        status = DownloadTask.Status.QUEUED,
        downloaded = 0,
        total = 0,
        progress = 0.0,
        filePath = "",
        error = "",
    )
}