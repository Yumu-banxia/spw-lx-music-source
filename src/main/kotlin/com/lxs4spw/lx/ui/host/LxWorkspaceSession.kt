package com.lxs4spw.lx.ui.host

import com.lxs4spw.lx.catalog.CatalogSearch
import com.lxs4spw.lx.core.ConfigStore
import com.lxs4spw.lx.core.DataPaths
import com.lxs4spw.lx.core.Log
import com.lxs4spw.lx.download.DownloadManager
import com.lxs4spw.lx.download.DownloadTask
import com.lxs4spw.lx.host.HostQueue
import com.lxs4spw.lx.host.HostCompatibility
import com.lxs4spw.lx.library.CatalogPlatforms
import com.lxs4spw.lx.library.ImportTargetPlanner
import com.lxs4spw.lx.library.MappingService
import com.lxs4spw.lx.library.PlaylistAutoSync
import com.lxs4spw.lx.library.PlaylistImporter
import com.lxs4spw.lx.library.PlaylistRecord
import com.lxs4spw.lx.library.PlaylistStore
import com.lxs4spw.lx.library.TrackRecord
import com.lxs4spw.lx.library.TrackStore
import com.lxs4spw.lx.source.SourceManager
import com.lxs4spw.lx.stream.StreamServer
import java.awt.Desktop
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.swing.JFileChooser
import javax.swing.UIManager

internal class LxWorkspaceSession : AutoCloseable {
    val state = LxUiState()
    private val executor: ExecutorService = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "spw-lx-ui-task").apply { isDaemon = true }
    }

    fun copyDiagnostics() {
        try {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(HostCompatibility.reportText()), null)
            state.sourceStatus = "宿主诊断已复制到剪贴板"
        } catch (t: Throwable) {
            state.sourceStatus = "复制诊断失败：${brief(t)}"
        }
    }

    fun openSourceUpdatePage() {
        val url = state.sourceUpdateUrl ?: return
        try {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI.create(url))
        } catch (t: Throwable) {
            state.sourceStatus = "打开音源更新页面失败：" + brief(t)
        }
    }

    fun dismissSourceUpdate() {
        SourceManager.dismissUpdateAlert()
        state.sourceUpdateLog = null
        state.sourceUpdateUrl = null
        state.sourceUpdateName = ""
    }

    fun refreshAll() {
        state.refreshPlaylists()
        state.refreshDownloads()
        state.refreshLibrary()
        state.refreshSource()
    }

    fun select(page: LxPage) {
        state.select(page)
        when (page) {
            LxPage.PLAYLISTS -> state.refreshPlaylists()
            LxPage.DOWNLOADS -> state.refreshDownloads()
            LxPage.LIBRARY -> state.refreshLibrary()
            LxPage.SOURCE -> state.refreshSource()
            LxPage.SEARCH -> Unit
        }
    }

    fun chooseLocalSource() {
        val file = chooseFile("选择 LX Music 音源文件", setOf("js", "json")) ?: return
        state.localPath = file.toString()
        state.networkUrl = ""
        state.sourceStatus = "已选择本地音源：${file.fileName}"
    }

    fun saveSourceFields(network: Boolean) {
        ConfigStore.setString("source.json", "script.url", if (network) state.networkUrl.trim() else "")
        ConfigStore.setString("source.json", "script.path", state.localPath.trim())
        ConfigStore.setString("source.json", "script.preferName", state.preferName.trim())
        ConfigStore.setString("source.json", "script.index", state.scriptIndex.trim().ifBlank { "0" })
    }

    fun loadNetworkSource() {
        if (state.networkUrl.trim().isEmpty()) {
            state.sourceStatus = "请填写网络音源地址"
            return
        }
        saveSourceFields(true)
        execute(
            setBusy = { state.sourceBusy = it },
            setStatus = { state.sourceStatus = it },
            busyText = "正在下载并初始化网络音源…",
            action = {
                val engine = SourceManager.reload()
                StreamServer.get()?.clearResolvedCache()
                "网络音源已载入：${engine.scriptName()}"
            },
            after = {
                state.refreshSource(silent = false)
                state.sourceStatus = "网络音源已载入：${state.sourceMeta}"
            },
        )
    }

    fun loadLocalSource() {
        if (state.localPath.trim().isEmpty()) {
            state.sourceStatus = "请选择本地音源文件"
            return
        }
        saveSourceFields(false)
        execute(
            setBusy = { state.sourceBusy = it },
            setStatus = { state.sourceStatus = it },
            busyText = "正在初始化本地音源…",
            action = {
                val engine = SourceManager.reload()
                StreamServer.get()?.clearResolvedCache()
                "本地音源已载入：${engine.scriptName()}"
            },
            after = {
                state.refreshSource(silent = false)
                state.sourceStatus = "本地音源已载入：${state.sourceMeta}"
            },
        )
    }

    fun reloadSource() {
        saveSourceFields(state.networkUrl.trim().isNotEmpty())
        execute(
            setBusy = { state.sourceBusy = it },
            setStatus = { state.sourceStatus = it },
            busyText = "正在重新载入音源…",
            action = {
                val engine = SourceManager.reload()
                StreamServer.get()?.clearResolvedCache()
                "音源已载入：${engine.scriptName()}"
            },
            after = {
                state.refreshSource(silent = false)
                state.sourceStatus = "音源已载入：${state.sourceMeta}"
            },
        )
    }

    fun search() {
        val query = state.searchQuery.trim()
        if (query.isEmpty()) {
            state.searchStatus = "请填写搜索词"
            return
        }
        val platform = state.searchPlatform
        val limit = state.searchLimit.coerceIn(5, 50)
        ConfigStore.setString("search.json", "search.query", query)
        ConfigStore.setString("search.json", "search.platform", platform)
        ConfigStore.setString("search.json", "search.limit", limit.toString())
        var found: List<TrackRecord> = emptyList()
        execute(
            setBusy = { state.searchBusy = it },
            setStatus = { state.searchStatus = it },
            busyText = "正在搜索 ${platformLabel(platform)}…",
            action = {
                val engine = SourceManager.ensureLoaded()
                if (!engine.supportsPlatform(platform)) {
                    throw IllegalStateException("当前 LX 音源未声明支持 ${platformLabel(platform)}")
                }
                found = CatalogSearch.search(platform, query, limit)
                "搜索完成：${found.size} 首"
            },
            after = {
                state.searchResults = found
                state.selectedSearchIds = emptySet()
                state.searchFocusedTrackId = null
                state.searchActiveTrackId = null
            },
        )
    }

    fun focusSearchTrack(trackId: String) {
        state.searchFocusedTrackId = trackId
    }

    fun toggleSearch(trackId: String) {
        state.selectedSearchIds = toggle(state.selectedSearchIds, trackId)
        state.searchFocusedTrackId = trackId
    }

    fun playSearchTrack(track: TrackRecord) {
        if (state.searchBusy) return
        if (state.searchActiveTrackId == track.id()) {
            state.searchStatus = "正在试听：${track.title()}"
            return
        }
        execute(
            setBusy = { state.searchBusy = it },
            setStatus = { state.searchStatus = it },
            busyText = "正在提交试听队列…",
            failurePrefix = "试听失败",
            action = {
                TrackStore.putAll(listOf(track))
                HostQueue.replaceQueue(listOf(track), 0)
                "已提交试听：${track.title()}"
            },
            after = { state.searchActiveTrackId = track.id() },
        )
    }

    fun downloadSearchTrack(track: TrackRecord) {
        if (track.qualityMap().entrySet().isEmpty()) {
            state.searchStatus = "该曲目没有可用下载音质"
            return
        }
        val quality = state.searchQuality
        ConfigStore.setString("downloads.json", "quality", quality)
        execute(
            setBusy = { state.searchBusy = it },
            setStatus = { state.searchStatus = it },
            busyText = "正在创建下载任务…",
            failurePrefix = "下载失败",
            action = {
                val tasks = DownloadManager.enqueue(listOf(track), quality)
                "已创建 ${tasks.size} 个下载任务，可在“下载”页查看进度"
            },
            after = { state.refreshDownloads() },
        )
    }

    fun importSearchTrack(track: TrackRecord) {
        requestSearchImport(listOf(track))
    }

    fun copySearchTitle(track: TrackRecord) {
        copySearchText(track.title(), "曲名")
    }

    fun copySearchArtist(track: TrackRecord) {
        copySearchText(track.artist(), "歌手")
    }

    fun selectAllSearch() {
        state.selectedSearchIds = state.searchResults.map { it.id() }.toSet()
    }

    fun clearSearchSelection() {
        state.selectedSearchIds = emptySet()
    }

    fun playSearchSelection() {
        val selected = state.selectedSearchTracks()
        if (selected.isEmpty()) {
            state.searchStatus = "请先选择曲目"
            return
        }
        execute(
            setBusy = { state.searchBusy = it },
            setStatus = { state.searchStatus = it },
            busyText = "正在提交试听队列…",
            action = {
                TrackStore.putAll(selected)
                HostQueue.replaceQueue(selected, 0)
                "已提交试听：${selected.first().title()}"
            },
            after = { state.searchActiveTrackId = selected.first().id() },
        )
    }

    fun importSearchSelection() {
        val selected = state.selectedSearchTracks()
        if (selected.isEmpty()) {
            state.searchStatus = "请先选择曲目"
            return
        }
        requestSearchImport(selected)
    }

    fun downloadSearchSelection() {
        val selected = state.selectedSearchTracks()
        if (selected.isEmpty()) {
            state.searchStatus = "请先选择曲目"
            return
        }
        val quality = state.searchQuality
        ConfigStore.setString("downloads.json", "quality", quality)
        execute(
            setBusy = { state.searchBusy = it },
            setStatus = { state.searchStatus = it },
            busyText = "正在创建下载任务…",
            action = {
                val tasks = DownloadManager.enqueue(selected, quality)
                "已创建 ${tasks.size} 个下载任务，可在“下载”页查看进度"
            },
            after = { state.refreshDownloads() },
        )
    }

    fun importDatabasePlaylists() {
        val configured = ConfigStore.getString("playlists.json", "lxDatabase", "").trim()
        val database = if (configured.isEmpty()) DataPaths.defaultLxDatabase() else Path.of(configured)
        execute(
            setBusy = { state.playlistBusy = it },
            setStatus = { state.playlistStatus = it },
            busyText = "正在读取并导入 LX Music 歌单…",
            action = {
                val imported = PlaylistAutoSync.syncIfChanged(database, true)
                imported?.summary() ?: "没有可导入歌单"
            },
            after = {
                state.refreshPlaylists()
                state.refreshLibrary()
            },
        )
    }

    fun choosePlaylistFile() {
        val file = chooseFile("选择 LX Music 歌单", setOf("lxmc", "json")) ?: return
        importPlaylistFile(file)
    }

    fun importPlaylistFile(file: Path) {
        execute(
            setBusy = { state.playlistBusy = it },
            setStatus = { state.playlistStatus = it },
            busyText = "正在导入 ${file.fileName}…",
            action = {
                val imported = PlaylistImporter.importLxmc(file)
                val write = PlaylistImporter.apply(imported)
                if (!write.ok()) throw IllegalStateException(write.summary())
                "${imported.summary()}；${write.summary()}"
            },
            after = {
                state.refreshPlaylists()
                state.refreshLibrary()
            },
        )
    }

    fun importTextPlaylist(name: String, platformLabel: String, content: String) {
        if (content.isBlank()) {
            state.playlistStatus = "文本歌单内容为空"
            return
        }
        val platform = platformCode(platformLabel)
        execute(
            setBusy = { state.playlistBusy = it },
            setStatus = { state.playlistStatus = it },
            busyText = "正在逐条搜索并映射文本歌单…",
            action = {
                val imported = PlaylistImporter.importTextContent(name.ifBlank { "文本歌单" }, content, platform)
                val write = PlaylistImporter.apply(imported)
                if (!write.ok()) throw IllegalStateException(write.summary())
                "${imported.summary()}；${write.summary()}"
            },
            after = {
                state.refreshPlaylists()
                state.refreshLibrary()
            },
        )
    }

    fun importPlatformPlaylist(platform: String, link: String) {
        if (link.isBlank()) {
            state.playlistStatus = "请填写平台歌单链接或歌单 ID"
            return
        }
        var imported: PlaylistImporter.ImportResult? = null
        execute(
            setBusy = { state.playlistBusy = it },
            setStatus = { state.playlistStatus = it },
            busyText = "正在读取平台歌单并映射曲目…",
            failurePrefix = "平台歌单读取失败",
            action = {
                val result = CatalogSearch.playlist(platform, link.trim(), 5000)
                val converted = PlaylistImporter.importPlatformPlaylist(result)
                if (converted.tracks().isEmpty()) {
                    throw IllegalStateException("平台歌单没有可用曲目")
                }
                imported = converted
                "${result.summary()}；读取完成，请选择目标歌单"
            },
            after = {
                state.refreshPlaylists()
                imported?.let(::requestPlatformImport)
            },
        )
    }

    fun confirmImportTarget(targetId: String, newPlaylistName: String) {
        val request = state.importTargetRequest ?: return
        val createNew = targetId == NEW_IMPORT_TARGET
        if (createNew && newPlaylistName.isBlank()) {
            when (request.source) {
                ImportTargetSource.SEARCH -> state.searchStatus = "歌单名称不能为空"
                ImportTargetSource.PLATFORM -> state.playlistStatus = "歌单名称不能为空"
            }
            return
        }
        state.refreshPlaylists()
        val destination = ImportTargetPlanner.resolve(
            state.playlists,
            targetId,
            createNew,
            request.suggestedId,
            newPlaylistName.ifBlank { request.suggestedName },
            request.suggestedDescription,
            request.tracks.map { it.id() },
        )
        val existing = state.playlists.firstOrNull { it.id() == destination.id() }
        if (existing != null && request.tracks.all { it.id() in existing.trackIds() }) {
            when (request.source) {
                ImportTargetSource.SEARCH -> state.searchStatus = "目标歌单已包含所选曲目"
                ImportTargetSource.PLATFORM -> state.playlistStatus = "目标歌单已包含所选曲目"
            }
            return
        }
        state.importTargetRequest = null
        val setBusy: (Boolean) -> Unit
        val setStatus: (String) -> Unit
        when (request.source) {
            ImportTargetSource.SEARCH -> {
                setBusy = { state.searchBusy = it }
                setStatus = { state.searchStatus = it }
            }
            ImportTargetSource.PLATFORM -> {
                setBusy = { state.playlistBusy = it }
                setStatus = { state.playlistStatus = it }
            }
        }
        execute(
            setBusy = setBusy,
            setStatus = setStatus,
            busyText = "正在导入曲目并同步目标歌单…",
            failurePrefix = "导入歌单失败",
            action = {
                TrackStore.putAll(request.tracks)
                PlaylistStore.upsert(destination)
                val result = MappingService.syncNow()
                if (!result.ok()) throw IllegalStateException(result.summary())
                if (request.source == ImportTargetSource.SEARCH) {
                    ConfigStore.setString("search.json", "import.lastPlaylistId", destination.id())
                }
                "已导入 ${request.tracks.size} 首到「${destination.name()}」"
            },
            after = {
                state.refreshPlaylists()
                state.refreshLibrary()
            },
        )
    }

    fun cancelImportTarget() {
        val source = state.importTargetRequest?.source
        state.importTargetRequest = null
        when (source) {
            ImportTargetSource.SEARCH -> state.searchStatus = "已取消导入歌单"
            ImportTargetSource.PLATFORM -> state.playlistStatus = "已取消导入歌单"
            null -> Unit
        }
    }

    private fun requestSearchImport(tracks: List<TrackRecord>) {
        if (tracks.isEmpty()) {
            state.searchStatus = "请先选择曲目"
            return
        }
        state.refreshPlaylists()
        val query = state.searchQuery.trim().ifEmpty { "手动选择" }
        val lastTarget = ConfigStore.getString("search.json", "import.lastPlaylistId", "").trim()
        state.importTargetRequest = ImportTargetRequest(
            tracks = tracks,
            source = ImportTargetSource.SEARCH,
            defaultNew = false,
            preferredPlaylistId = lastTarget.ifBlank { null },
            suggestedId = "search",
            suggestedName = "LX 音源 · $query",
            suggestedDescription = "搜索词：$query",
        )
        state.searchStatus = "请选择导入目标歌单"
    }

    private fun requestPlatformImport(imported: PlaylistImporter.ImportResult) {
        val proposed = imported.playlists().firstOrNull()
        state.importTargetRequest = ImportTargetRequest(
            tracks = imported.tracks(),
            source = ImportTargetSource.PLATFORM,
            defaultNew = true,
            preferredPlaylistId = null,
            suggestedId = proposed?.id().orEmpty(),
            suggestedName = proposed?.name().orEmpty().ifBlank { "平台导入歌单" },
            suggestedDescription = proposed?.description().orEmpty().ifBlank { "从平台歌单导入" },
        )
        state.playlistStatus = "平台歌单已读取，请选择目标歌单"
    }
    fun togglePlaylistSelection(id: String) {
        state.selectedPlaylistIds = if (id in state.selectedPlaylistIds) {
            state.selectedPlaylistIds - id
        } else {
            state.selectedPlaylistIds + id
        }
    }

    fun selectVisiblePlaylists() {
        state.selectedPlaylistIds = state.selectedPlaylistIds + filteredPlaylists().map { it.id() }.toSet()
    }

    fun clearPlaylistSelection() {
        state.selectedPlaylistIds = emptySet()
    }

    fun filteredPlaylists(): List<PlaylistRecord> {
        val query = state.playlistFilter.trim()
        if (query.isEmpty()) return state.playlists
        return state.playlists.filter { playlist ->
            playlist.name().contains(query, ignoreCase = true) ||
                playlist.description().contains(query, ignoreCase = true)
        }
    }
    fun playSelectedPlaylist() {
        val playlist = selectedPlaylists().firstOrNull()
        if (playlist == null) {
            state.playlistStatus = "请先选择歌单"
            return
        }
        playPlaylist(playlist)
    }

    fun playPlaylist(playlist: PlaylistRecord) {
        execute(
            setBusy = { state.playlistBusy = it },
            setStatus = { state.playlistStatus = it },
            busyText = "正在提交歌单播放队列…",
            action = {
                val tracks = tracksFor(playlist)
                if (tracks.isEmpty()) throw IllegalStateException("该歌单没有可用曲目映射")
                HostQueue.replaceQueue(tracks, 0)
                "已提交播放：${playlist.name()}，共 ${tracks.size} 首"
            },
        )
    }

    fun downloadSelectedPlaylist() {
        val playlist = selectedPlaylists().firstOrNull()
        if (playlist == null) {
            state.playlistStatus = "请先选择歌单"
            return
        }
        downloadPlaylist(playlist)
    }

    fun downloadPlaylist(playlist: PlaylistRecord) {
        val quality = ConfigStore.getString("downloads.json", "quality", "auto").trim()
        execute(
            setBusy = { state.playlistBusy = it },
            setStatus = { state.playlistStatus = it },
            busyText = "正在创建歌单下载任务…",
            action = {
                val tracks = tracksFor(playlist)
                if (tracks.isEmpty()) throw IllegalStateException("该歌单没有可用曲目映射")
                val tasks = DownloadManager.enqueue(tracks, quality)
                "已创建 ${tasks.size} 个下载任务，可在“下载”页查看进度"
            },
            after = { state.refreshDownloads() },
        )
    }

    fun openPlaylistDetail(playlist: PlaylistRecord) {
        state.playlistDetail = PlaylistDetailState(playlist, tracksFor(playlist))
    }

    fun closePlaylistDetail() {
        state.playlistDetail = null
    }

    fun playPlaylistTrack(playlist: PlaylistRecord, trackId: String) {
        val tracks = tracksFor(playlist)
        val index = tracks.indexOfFirst { it.id() == trackId }
        if (index < 0) {
            state.playlistStatus = "该曲目已不在歌单中"
            return
        }
        execute(
            setBusy = { state.playlistBusy = it },
            setStatus = { state.playlistStatus = it },
            busyText = "正在提交单曲播放队列…",
            action = {
                HostQueue.replaceQueue(tracks, index)
                "已提交播放：${tracks[index].title()}"
            },
        )
    }

    fun downloadPlaylistTrack(track: TrackRecord) {
        val quality = ConfigStore.getString("downloads.json", "quality", "auto").trim()
        execute(
            setBusy = { state.playlistBusy = it },
            setStatus = { state.playlistStatus = it },
            busyText = "正在创建单曲下载任务…",
            action = {
                val tasks = DownloadManager.enqueue(listOf(track), quality)
                "已创建 ${tasks.size} 个下载任务，可在“下载”页查看进度"
            },
            after = { state.refreshDownloads() },
        )
    }

    fun requestRemovePlaylistTrack(playlist: PlaylistRecord, track: TrackRecord) {
        state.confirmRequest = ConfirmRequest(
            title = "从歌单移除曲目",
            message = "仅从“${playlist.name()}”移除“${track.title()}”，曲库映射与本地音频文件保持原样。",
            confirmText = "移除",
            destructive = true,
        ) { removePlaylistTrack(playlist, track) }
    }

    private fun removePlaylistTrack(playlist: PlaylistRecord, track: TrackRecord) {
        execute(
            setBusy = { state.playlistBusy = it },
            setStatus = { state.playlistStatus = it },
            busyText = "正在移除歌单曲目…",
            action = {
                val remaining = playlist.trackIds() - track.id()
                PlaylistStore.upsert(playlist.withTrackIds(remaining))
                val result = MappingService.syncNow()
                if (!result.ok()) throw IllegalStateException(result.summary())
                "已从歌单移除：${track.title()}"
            },
            after = {
                state.refreshPlaylists()
                state.refreshLibrary()
            },
        )
    }
    fun requestRemoveSelectedPlaylists() {
        val selected = selectedPlaylists()
        if (selected.isEmpty()) {
            state.playlistStatus = "请先选择歌单"
            return
        }
        state.confirmRequest = ConfirmRequest(
            title = "移除歌单映射",
            message = "从 SPW 曲库移除选中的 ${selected.size} 个 LX 歌单？歌曲映射与本地文件会保留。",
            confirmText = "移除",
            destructive = true,
        ) { removePlaylists(selected) }
    }

    private fun removePlaylists(selected: List<PlaylistRecord>) {
        execute(
            setBusy = { state.playlistBusy = it },
            setStatus = { state.playlistStatus = it },
            busyText = "正在移除歌单映射…",
            action = {
                selected.forEach { PlaylistStore.remove(it.id()) }
                val result = MappingService.syncNow()
                if (!result.ok()) throw IllegalStateException(result.summary())
                "已移除 ${selected.size} 个歌单映射；歌曲映射与本地文件仍保留"
            },
            after = {
                state.refreshPlaylists()
                state.refreshLibrary()
            },
        )
    }

    fun cancelSelectedDownloads() {
        val selected = state.downloads.filter { it.id in state.selectedDownloadIds }
        selected.forEach { DownloadManager.cancel(it.id) }
        state.refreshDownloads()
    }

    fun retrySelectedDownloads() {
        val retryable = state.downloads.filter {
            it.id in state.selectedDownloadIds &&
                (it.status == DownloadTask.Status.FAILED || it.status == DownloadTask.Status.CANCELLED)
        }
        retryable.forEach { DownloadManager.retry(it.id) }
        state.refreshDownloads()
    }

    fun selectAllDownloads() {
        state.selectedDownloadIds = state.downloads.map { it.id }.toSet()
    }

    fun clearDownloadSelection() {
        state.selectedDownloadIds = emptySet()
    }

    fun clearFinishedDownloads() {
        DownloadManager.clearFinished()
        state.refreshDownloads()
    }

    fun syncLibrary() {
        execute(
            setBusy = { state.libraryBusy = it },
            setStatus = { state.libraryStatus = it },
            busyText = "正在同步曲目与歌单映射…",
            failurePrefix = "同步映射失败",
            action = {
                val result = MappingService.syncNow()
                if (!result.ok()) throw IllegalStateException(result.summary())
                "同步完成：${result.summary()}"
            },
            after = { state.refreshLibrary() },
        )
    }

    fun playLibraryTrack(track: TrackRecord) {
        if (state.libraryBusy) return
        execute(
            setBusy = { state.libraryBusy = it },
            setStatus = { state.libraryStatus = it },
            busyText = "正在提交曲目播放队列…",
            failurePrefix = "试听失败",
            action = {
                HostQueue.replaceQueue(listOf(track), 0)
                "已提交播放：${track.title()}"
            },
        )
    }

    fun downloadLibraryTrack(track: TrackRecord) {
        if (track.qualityMap().entrySet().isEmpty()) {
            state.libraryStatus = "该曲目没有可用下载音质"
            return
        }
        val quality = state.searchQuality
        ConfigStore.setString("downloads.json", "quality", quality)
        execute(
            setBusy = { state.libraryBusy = it },
            setStatus = { state.libraryStatus = it },
            busyText = "正在创建下载任务…",
            failurePrefix = "下载失败",
            action = {
                val tasks = DownloadManager.enqueue(listOf(track), quality)
                "已创建 ${tasks.size} 个下载任务，可在“下载”页查看进度"
            },
            after = { state.refreshDownloads() },
        )
    }

    fun copyLibraryTitle(track: TrackRecord) {
        copyLibraryText(track.title(), "曲名")
    }

    fun copyLibraryArtist(track: TrackRecord) {
        copyLibraryText(track.artist(), "歌手")
    }

    fun selectVisibleLibrary() {
        state.selectedLibraryIds = state.selectedLibraryIds +
            state.visibleLibraryTracks().map { it.id() }.toSet()
    }

    fun clearLibrarySelection() {
        state.selectedLibraryIds = emptySet()
    }

    fun playSelectedLibrary() {
        val tracks = state.selectedLibraryTracks()
        if (tracks.isEmpty()) {
            state.libraryStatus = "请先选择曲目"
            return
        }
        execute(
            setBusy = { state.libraryBusy = it },
            setStatus = { state.libraryStatus = it },
            busyText = "正在提交曲目播放队列…",
            action = {
                HostQueue.replaceQueue(tracks, 0)
                "已提交播放：${tracks.first().title()}"
            },
        )
    }

    fun requestRemoveSelectedLibrary() {
        val selected = state.selectedLibraryTracks()
        if (selected.isEmpty()) {
            state.libraryStatus = "请先选择曲目"
            return
        }
        state.confirmRequest = ConfirmRequest(
            title = "移除曲目映射",
            message = "从 LX 映射和关联歌单移除选中的 ${selected.size} 首曲目？已下载的本地文件会保留。",
            confirmText = "移除",
            destructive = true,
        ) { removeLibraryTracks(selected) }
    }

    fun requestRemoveLibraryTrack(track: TrackRecord) {
        state.confirmRequest = ConfirmRequest(
            title = "移除曲目映射",
            message = "从 LX 映射和关联歌单移除「${track.title()}」？已下载的本地文件会保留。",
            confirmText = "移除",
            destructive = true,
        ) { removeLibraryTracks(listOf(track)) }
    }

    private fun removeLibraryTracks(selected: List<TrackRecord>) {
        execute(
            setBusy = { state.libraryBusy = it },
            setStatus = { state.libraryStatus = it },
            busyText = "正在移除曲目映射…",
            failurePrefix = "移除映射失败",
            action = {
                selected.forEach {
                    PlaylistStore.removeTrackFromAll(it.id())
                    TrackStore.remove(it.id())
                }
                val result = MappingService.syncNow()
                if (!result.ok()) throw IllegalStateException(result.summary())
                "已移除 ${selected.size} 首映射；下载的本地文件仍保留"
            },
            after = {
                state.refreshLibrary()
                state.refreshPlaylists()
            },
        )
    }

    fun requestClearAllMappings() {
        state.confirmRequest = ConfirmRequest(
            title = "清空全部映射",
            message = "清空 LX 模组写入 SPW 曲库的全部曲目与歌单映射？下载的本地文件会保留。",
            confirmText = "清空",
            destructive = true,
            action = ::clearAllMappings,
        )
    }

    private fun clearAllMappings() {
        execute(
            setBusy = { state.libraryBusy = it },
            setStatus = { state.libraryStatus = it },
            busyText = "正在清空曲库映射…",
            failurePrefix = "清空映射失败",
            action = {
                val result = MappingService.clearAllMappings()
                if (!result.ok()) throw IllegalStateException(result.summary())
                "已清空映射：${result.summary()}"
            },
            after = {
                state.refreshLibrary()
                state.refreshPlaylists()
            },
        )
    }

    fun chooseDownloadDirectory() {
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) } catch (_: Throwable) { }
        val chooser = JFileChooser(DownloadManager.downloadDirectory().toFile()).apply {
            dialogTitle = "选择 LX 下载目录"
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            DownloadManager.setDownloadDirectory(chooser.selectedFile.toPath())
            state.refreshDownloads()
        }
    }

    fun openDownloadDirectory() {
        val directory = DownloadManager.downloadDirectory()
        try {
            Files.createDirectories(directory)
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(directory.toFile())
            state.downloadStatus = "下载目录：$directory"
        } catch (t: Throwable) {
            state.downloadStatus = "打开下载目录失败：${brief(t)}"
        }
    }

    fun setConfirmRequest(value: ConfirmRequest?) {
        state.confirmRequest = value
    }

    private fun selectedPlaylists(): List<PlaylistRecord> =
        state.playlists.filter { it.id() in state.selectedPlaylistIds }

    private fun tracksFor(playlist: PlaylistRecord): List<TrackRecord> =
        playlist.trackIds().mapNotNull(TrackStore::get)

    private fun copyLibraryText(value: String, label: String) {
        if (value.isBlank()) {
            state.libraryStatus = "$label 为空，无法复制"
            return
        }
        try {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(value), null)
            state.libraryStatus = "$label 已复制到剪贴板"
        } catch (t: Throwable) {
            state.libraryStatus = "复制$label 失败：${brief(t)}"
        }
    }

    private fun copySearchText(value: String, label: String) {
        if (value.isBlank()) {
            state.searchStatus = "$label 为空，无法复制"
            return
        }
        try {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(value), null)
            state.searchStatus = "$label 已复制到剪贴板"
        } catch (t: Throwable) {
            state.searchStatus = "复制$label 失败：${brief(t)}"
        }
    }

    private fun chooseFile(title: String, extensions: Set<String>): Path? {
        val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
        dialog.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in extensions }
        dialog.isVisible = true
        val filename = dialog.file ?: return null
        val directory = dialog.directory ?: return null
        return Path.of(directory, filename)
    }

    private fun execute(
        setBusy: (Boolean) -> Unit,
        setStatus: (String) -> Unit,
        busyText: String,
        action: () -> String,
        after: () -> Unit = {},
        failurePrefix: String = "操作失败",
    ) {
        setBusy(true)
        setStatus(busyText)
        executor.submit {
            try {
                val message = action()
                EventQueue.invokeLater {
                    setBusy(false)
                    setStatus(message)
                    after()
                }
            } catch (t: Throwable) {
                Log.w("host-ui", "界面操作失败：$busyText", t)
                val message = "$failurePrefix：${brief(t)}"
                EventQueue.invokeLater {
                    setBusy(false)
                    setStatus(message)
                }
            }
        }
    }

    override fun close() {
        executor.shutdownNow()
    }
}

internal fun platformLabel(code: String): String = CatalogPlatforms.displayName(code)

internal fun platformCode(label: String): String = when (label) {
    "酷我音乐" -> "kw"
    "酷狗音乐" -> "kg"
    "QQ 音乐" -> "tx"
    "网易云音乐" -> "wy"
    "咪咕音乐" -> "mg"
    else -> "wy"
}

internal fun toggle(current: Set<String>, id: String): Set<String> =
    if (id in current) current - id else current + id

internal fun brief(error: Throwable?): String {
    var root = error
    while (root?.cause != null && root.cause !== root) root = root.cause
    if (root == null) return "未知异常"
    val type = root.javaClass.simpleName.ifBlank { root.javaClass.name }
    val detail = root.message?.takeIf { it.isNotBlank() && it != "null" }
    val message = if (detail == null || detail.contains(type)) type else "$type：$detail"
    return if (message.length <= 260) message else message.take(260) + "…"
}
