package com.lxs4spw.lx.ui.host

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lxs4spw.lx.core.ConfigStore
import com.lxs4spw.lx.download.DownloadManager
import com.lxs4spw.lx.download.DownloadTask
import com.lxs4spw.lx.host.HostCompatibility
import com.lxs4spw.lx.library.CatalogPlatforms
import com.lxs4spw.lx.library.Library
import com.lxs4spw.lx.library.MappingService
import com.lxs4spw.lx.library.PlaylistRecord
import com.lxs4spw.lx.library.PlaylistStore
import com.lxs4spw.lx.library.TrackRecord
import com.lxs4spw.lx.library.TrackStore
import com.lxs4spw.lx.source.SourceManager
import java.text.SimpleDateFormat
import java.util.Date

internal enum class WorkspaceHostMode(val label: String) {
    INLINE("宿主内嵌"),
    OVERLAY("主窗口覆盖层");
}

internal enum class LxPage(val title: String, val detail: String) {
    SOURCE("音源", "载入与管理 LX 自定义音源"),
    SEARCH("搜索", "跨平台搜索、试听、导入与下载"),
    PLAYLISTS("歌单", "导入 LX 歌单并同步到 SPW 曲库"),
    DOWNLOADS("下载", "查看队列、进度与断点续传"),
    LIBRARY("曲库", "管理远端映射与本地下载曲目"),
}

internal data class SourceCapability(
    val code: String,
    val label: String,
    val qualities: List<String>,
    val actions: List<String>,
)

internal data class DownloadView(
    val id: String,
    val title: String,
    val artist: String,
    val quality: String,
    val status: DownloadTask.Status,
    val downloaded: Long,
    val total: Long,
    val progress: Double,
    val filePath: String,
    val error: String,
)

internal data class PlaylistDetailState(
    val playlist: PlaylistRecord,
    val tracks: List<TrackRecord>,
)

internal data class ConfirmRequest(
    val title: String,
    val message: String,
    val confirmText: String,
    val destructive: Boolean,
    val action: () -> Unit,
)

internal enum class ImportTargetSource {
    SEARCH,
    PLATFORM,
}

internal data class ImportTargetRequest(
    val tracks: List<TrackRecord>,
    val source: ImportTargetSource,
    val defaultNew: Boolean,
    val preferredPlaylistId: String?,
    val suggestedId: String,
    val suggestedName: String,
    val suggestedDescription: String,
)

internal const val NEW_IMPORT_TARGET = "__new__"

internal fun defaultImportTarget(request: ImportTargetRequest, options: List<Pair<String, String>>): String = when {
    request.defaultNew -> NEW_IMPORT_TARGET
    request.preferredPlaylistId != null && options.any { it.second == request.preferredPlaylistId } ->
        request.preferredPlaylistId
    request.source == ImportTargetSource.SEARCH && options.any { it.second == "search" } -> "search"
    else -> NEW_IMPORT_TARGET
}

internal class LxUiState {
    var page by mutableStateOf(LxPage.SOURCE)
    var active by mutableStateOf(false)

    var networkUrl by mutableStateOf(ConfigStore.getString("source.json", "script.url", ""))
    var localPath by mutableStateOf(ConfigStore.getString("source.json", "script.path", ""))
    var preferName by mutableStateOf(ConfigStore.getString("source.json", "script.preferName", ""))
    var scriptIndex by mutableStateOf(ConfigStore.getString("source.json", "script.index", "0"))
    var sourceBusy by mutableStateOf(false)
    var sourceStatus by mutableStateOf("准备载入 LX 音源")
    var sourceMeta by mutableStateOf("尚未载入音源")
    var sourceCapabilities by mutableStateOf<List<SourceCapability>>(emptyList())
    var compatibilityStatus by mutableStateOf(SourceManager.compatibilitySummary())
    var sourceUpdateLog by mutableStateOf<String?>(null)
    var sourceUpdateUrl by mutableStateOf<String?>(null)
    var sourceUpdateName by mutableStateOf("")
    var hostStatus by mutableStateOf("正在检查宿主兼容状态")

    var searchQuery by mutableStateOf(ConfigStore.getString("search.json", "search.query", ""))
    var searchPlatform by mutableStateOf(ConfigStore.getString("search.json", "search.platform", "wy"))
    var searchLimit by mutableStateOf(ConfigStore.getInt("search.json", "search.limit", 20).coerceIn(5, 50))
    var searchQuality by mutableStateOf(ConfigStore.getString("downloads.json", "quality", "auto"))
    var searchBusy by mutableStateOf(false)
    var searchStatus by mutableStateOf("输入关键词后开始搜索")
    var searchResults by mutableStateOf<List<TrackRecord>>(emptyList())
    var selectedSearchIds by mutableStateOf<Set<String>>(emptySet())
    var searchFocusedTrackId by mutableStateOf<String?>(null)
    var searchActiveTrackId by mutableStateOf<String?>(null)
    var searchImportedIds by mutableStateOf<Set<String>>(emptySet())

    var playlists by mutableStateOf<List<PlaylistRecord>>(emptyList())
    var selectedPlaylistIds by mutableStateOf<Set<String>>(emptySet())
    var playlistBusy by mutableStateOf(false)
    var playlistStatus by mutableStateOf("支持 LX Music 数据库、.lxmc、.json 与文本歌单")
    var playlistDetail by mutableStateOf<PlaylistDetailState?>(null)
    var playlistFilter by mutableStateOf("")

    var downloads by mutableStateOf<List<DownloadView>>(emptyList())
    var selectedDownloadIds by mutableStateOf<Set<String>>(emptySet())
    var downloadBusy by mutableStateOf(false)
    var downloadStatus by mutableStateOf("下载任务队列")
    var downloadNamePattern by mutableStateOf(ConfigStore.getString("downloads.json", "fileNamePattern", "{artist} - {title}"))

    var libraryTracks by mutableStateOf<List<TrackRecord>>(emptyList())
    var selectedLibraryIds by mutableStateOf<Set<String>>(emptySet())
    var libraryFilter by mutableStateOf("")
    var librarySourceFilter by mutableStateOf("all")
    var libraryBusy by mutableStateOf(false)
    var libraryStatus by mutableStateOf("尚未同步曲库映射")

    var textPlaylistDialog by mutableStateOf(false)
    var platformPlaylistDialog by mutableStateOf(false)
    var importTargetRequest by mutableStateOf<ImportTargetRequest?>(null)
    var confirmRequest by mutableStateOf<ConfirmRequest?>(null)

    fun select(page: LxPage) {
        this.page = page
    }

    fun refreshPlaylists() {
        playlists = PlaylistStore.snapshot()
        searchImportedIds = playlists.flatMap { it.trackIds() }.toSet()
        selectedPlaylistIds = selectedPlaylistIds.intersect(playlists.map { it.id() }.toSet())
        playlistDetail = playlistDetail?.let { detail ->
            playlists.firstOrNull { it.id() == detail.playlist.id() }?.let { playlist ->
                PlaylistDetailState(playlist, playlist.trackIds().mapNotNull(TrackStore::get))
            }
        }
    }

    fun updateDownloadNamePattern(value: String) {
        downloadNamePattern = value
        ConfigStore.setString("downloads.json", "fileNamePattern", value)
    }

    fun refreshDownloads() {
        downloads = DownloadManager.snapshot().map { task ->
            DownloadView(
                task.id(), task.title(), task.artist(), task.quality(), task.status(),
                task.downloaded(), task.total(), task.progress(), task.filePath(), task.error(),
            )
        }
        selectedDownloadIds = selectedDownloadIds.intersect(downloads.map { it.id }.toSet())
        downloadStatus = "下载目录：${DownloadManager.downloadDirectory()}；任务 ${downloads.size} 个"
    }

    fun refreshLibrary() {
        libraryTracks = TrackStore.snapshot()
        selectedLibraryIds = selectedLibraryIds.intersect(libraryTracks.map { it.id() }.toSet())
        val last: Library.WriteResult? = MappingService.lastResult()
        val at = MappingService.lastSyncAt()
        val sync = if (at <= 0) "尚未同步" else {
            val time = SimpleDateFormat("HH:mm:ss").format(Date(at))
            "$time ${last?.summary().orEmpty()}"
        }
        libraryStatus = "映射曲目 ${libraryTracks.size} 首，歌单 ${PlaylistStore.snapshot().size} 个；$sync"
    }

    fun refreshSource(silent: Boolean = true) {
        hostStatus = HostCompatibility.summary()
        compatibilityStatus = SourceManager.compatibilitySummary()
        val updateAlert = SourceManager.updateAlert()
        if (updateAlert == null) {
            sourceUpdateLog = null
            sourceUpdateUrl = null
        } else {
            sourceUpdateLog = updateAlert.get("log")?.asString?.takeIf { it.isNotBlank() }
            sourceUpdateUrl = updateAlert.get("updateUrl")?.asString?.takeIf { it.isNotBlank() }
            sourceUpdateName = if (SourceManager.isLoaded()) sourceMeta else ""
        }
        if (SourceManager.isLoaded()) {
            val engine = SourceManager.ensureLoaded()
            sourceMeta = engine.scriptName()
            if (stateUpdateAlertPresent()) sourceUpdateName = sourceMeta
            sourceCapabilities = engine.declaredSources().keySet().map { code ->
                val actions = listOf(
                    "musicUrl" to "播放",
                    "lyric" to "歌词",
                    "pic" to "封面",
                ).filter { (action, _) -> engine.supportsAction(code, action) }.map { it.second }
                SourceCapability(code, CatalogPlatforms.displayName(code), engine.qualities(code), actions)
            }
            if (silent) sourceStatus = "音源已就绪：${engine.scriptName()}"
        } else {
            sourceCapabilities = emptyList()
            sourceMeta = "尚未载入音源"
            if (silent) sourceStatus = SourceManager.statusText()
        }
    }

    private fun stateUpdateAlertPresent(): Boolean = sourceUpdateLog != null

    fun selectedSearchTracks(): List<TrackRecord> = searchResults.filter { it.id in selectedSearchIds }

    fun selectedLibraryTracks(): List<TrackRecord> = visibleLibraryTracks().filter { it.id in selectedLibraryIds }

    fun visibleLibraryTracks(): List<TrackRecord> {
        val query = libraryFilter.trim().lowercase()
        return libraryTracks.filter { track ->
            val sourceMatch = when (librarySourceFilter) {
                "local" -> track.locallyStored()
                "remote" -> !track.locallyStored()
                else -> true
            }
            val queryMatch = query.isEmpty() || track.title().lowercase().contains(query) ||
                track.artist().lowercase().contains(query) || track.album().lowercase().contains(query)
            sourceMatch && queryMatch
        }
    }
}
