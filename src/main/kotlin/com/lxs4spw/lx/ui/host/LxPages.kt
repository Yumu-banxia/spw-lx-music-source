@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)
package com.lxs4spw.lx.ui.host

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lxs4spw.lx.download.DownloadTask
import com.lxs4spw.lx.library.CatalogPlatforms
import com.lxs4spw.lx.library.PlaylistRecord
import com.lxs4spw.lx.library.TrackRecord
import com.moriafly.salt.ui.ItemContainer
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.dialog.BasicDialog
import kotlinx.coroutines.delay

internal fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0) return "--:--"
    val seconds = durationMs / 1000
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}

internal fun formatBytes(bytes: Long): String = when {
    bytes < 0 -> "未知"
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    else -> "%.2f GB".format(bytes / 1024.0 / 1024.0 / 1024.0)
}

internal fun downloadStatusLabel(status: DownloadTask.Status): String = when (status) {
    DownloadTask.Status.QUEUED -> "排队中"
    DownloadTask.Status.RUNNING -> "下载中"
    DownloadTask.Status.COMPLETED -> "已完成"
    DownloadTask.Status.FAILED -> "失败"
    DownloadTask.Status.CANCELLED -> "已取消"
}

internal fun qualityLabel(quality: String): String = when (quality) {
    "auto" -> "自动选择最高"
    "128k" -> "标准 128k"
    "320k" -> "较高 320k"
    "flac" -> "无损 FLAC"
    "flac24bit" -> "高解析 FLAC 24bit"
    else -> quality
}

@Composable
internal fun LxWorkspaceContent(session: LxWorkspaceSession, close: () -> Unit) {
    val state = session.state
    LaunchedEffect(state.page) {
        if (state.page == LxPage.DOWNLOADS) {
            while (true) {
                state.refreshDownloads()
                delay(650)
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val narrow = maxWidth < 760.dp
        val gutter = if (narrow) 16.dp else 28.dp
        val contentWidth = minOf(maxWidth, 1360.dp)
        val busy = when (state.page) {
            LxPage.SOURCE -> state.sourceBusy
            LxPage.SEARCH -> state.searchBusy
            LxPage.PLAYLISTS -> state.playlistBusy
            LxPage.DOWNLOADS -> state.downloadBusy
            LxPage.LIBRARY -> state.libraryBusy
        }
        Column(
            Modifier.width(contentWidth).fillMaxHeight().padding(horizontal = gutter, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LxHeader(state.page, busy, close, state.hostStatus)
            if (narrow) {
                LxTabs(LxPage.entries.map { it.title }, state.page.ordinal,
                    { session.select(LxPage.entries[it]) }, Modifier.fillMaxWidth())
            }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                if (!narrow) LxNavigationRail(state.page, session::select)
                Box(Modifier.weight(1f).fillMaxHeight()) { LxPageBody(session) }
            }
        }
    }

    state.confirmRequest?.let { request ->
        LxConfirmDialog(request) { state.confirmRequest = null }
    }
    if (state.textPlaylistDialog) LxTextPlaylistDialog(session)
    if (state.platformPlaylistDialog) LxPlatformPlaylistDialog(session)
    state.playlistDetail?.let { LxPlaylistDetailDialog(session) }
}

@Composable
private fun LxPageBody(session: LxWorkspaceSession) {
    when (session.state.page) {
        LxPage.SOURCE -> LxSourcePage(session)
        LxPage.SEARCH -> LxSearchPage(session)
        LxPage.PLAYLISTS -> LxPlaylistPage(session)
        LxPage.DOWNLOADS -> LxDownloadPage(session)
        LxPage.LIBRARY -> LxLibraryPage(session)
    }
}

@Composable
private fun LxSourcePage(session: LxWorkspaceSession) {
    val state = session.state
    LxPageLayout(state.sourceStatus, state.sourceStatus.startsWith("操作失败")) {
        LxSectionTitle("自定义音源", "网络地址优先于本地文件；导入后立即在当前进程内初始化。")
        LxTextInput(
            label = "网络音源地址",
            value = state.networkUrl,
            onChange = { state.networkUrl = it },
            hint = "https://example.com/lx-source",
        )
        LxActionRow {
            LxButton("下载并载入", session::loadNetworkSource, primary = true, glyph = LxGlyph.Download, enabled = !state.sourceBusy)
            LxButton("重新载入", session::reloadSource, glyph = LxGlyph.Refresh, enabled = !state.sourceBusy)
        }

        LxSectionTitle("宿主兼容", state.hostStatus)
        LxSection {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(state.hostStatus, Modifier.weight(1f), color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub, maxLines = 3, overflow = TextOverflow.Ellipsis)
                LxButton("复制诊断", session::copyDiagnostics, glyph = LxGlyph.Check)
            }
        }

        LxSectionTitle("本地音源", "支持独立 JavaScript、LX 音源索引 JSON 与 gz_ 压缩脚本。")
        LxTextInput(
            label = "音源文件或索引",
            value = state.localPath,
            onChange = { state.localPath = it },
            hint = "留空时尝试读取 LX Music 的 user_api.json",
        )
        LxActionRow {
            LxButton("选择文件", session::chooseLocalSource, glyph = LxGlyph.Folder)
            LxButton("载入本地音源", session::loadLocalSource, primary = true, glyph = LxGlyph.Plus, enabled = !state.sourceBusy)
        }

        LxSectionTitle("索引选择", "索引包含多个音源时，按名称筛选；名称未命中时使用序号。")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                LxTextInput("名称筛选", state.preferName, { state.preferName = it }, "留空使用序号")
            }
            Box(Modifier.width(116.dp)) {
                LxTextInput("索引序号", state.scriptIndex, { state.scriptIndex = it }, "0")
            }
        }

        LxSectionTitle("当前音源能力", state.sourceMeta)
        LxSection {
            if (state.sourceCapabilities.isEmpty()) {
                ItemContainer {
                    LxEmptyState("尚未载入音源", "完成上方配置后可查看平台与音质能力。", LxGlyph.Music)
                }
            } else {
                state.sourceCapabilities.forEachIndexed { index, capability ->
                    if (index > 0) LxDivider()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(SaltTheme.colors.highlight.copy(alpha = .14f)),
                            contentAlignment = Alignment.Center,
                        ) { LxGlyphIcon(LxGlyph.Music, SaltTheme.colors.highlight, Modifier.size(17.dp)) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(capability.label)
                            Text(
                                "平台代码 ${capability.code} · ${capability.qualities.size} 个音质档位",
                                color = SaltTheme.colors.subText,
                                style = SaltTheme.textStyles.sub,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                capability.qualities.joinToString(" / ").ifBlank { "未声明音质" },
                                color = SaltTheme.colors.subText,
                                style = SaltTheme.textStyles.sub,
                                textAlign = TextAlign.End,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                capability.actions.forEach { action -> LxTag(action, accent = true) }
                            }
                        }
                    }
                }
            }
        }

    }
}

@Composable
private fun LxSearchPage(session: LxWorkspaceSession) {
    val state = session.state
    LxPageLayout(state.searchStatus, state.searchStatus.startsWith("操作失败")) {
        LxTextInput("搜索关键词", state.searchQuery, { state.searchQuery = it }, "歌曲名、歌手或组合关键词")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1.2f)) {
                LxSelect(
                    "平台",
                    state.searchPlatform,
                    listOf(
                        "酷我音乐" to "kw", "酷狗音乐" to "kg", "QQ 音乐" to "tx",
                        "网易云音乐" to "wy", "咪咕音乐" to "mg",
                    ),
                ) { state.searchPlatform = it }
            }
            Box(Modifier.weight(.8f)) {
                LxSelect(
                    "数量",
                    state.searchLimit.toString(),
                    listOf("10 首" to "10", "20 首" to "20", "30 首" to "30", "50 首" to "50"),
                ) { state.searchLimit = it.toIntOrNull() ?: 20 }
            }
            LxButton("搜索", session::search, primary = true, glyph = LxGlyph.Search, enabled = !state.searchBusy)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1.25f)) {
                LxSelect(
                    "下载音质",
                    state.searchQuality,
                    listOf("自动选择最高" to "auto", "标准 128k" to "128k", "较高 320k" to "320k",
                        "无损 FLAC" to "flac", "高解析 FLAC 24bit" to "flac24bit"),
                ) { state.searchQuality = it }
            }
            LxTag("已选 ${state.selectedSearchIds.size} 首", accent = state.selectedSearchIds.isNotEmpty())
            LxButton("试听选中", session::playSearchSelection, glyph = LxGlyph.Play, enabled = state.selectedSearchIds.isNotEmpty() && !state.searchBusy)
            LxButton("导入曲库", session::importSearchSelection, glyph = LxGlyph.Plus, enabled = state.selectedSearchIds.isNotEmpty() && !state.searchBusy)
            LxButton("下载选中", session::downloadSearchSelection, glyph = LxGlyph.Download, enabled = state.selectedSearchIds.isNotEmpty() && !state.searchBusy)
        }

        LxSectionTitle("搜索结果", if (state.searchResults.isEmpty()) "完成搜索后在此选择曲目" else "已选择 ${state.selectedSearchIds.size} / ${state.searchResults.size} 首")
        LxSection {
            if (state.searchResults.isEmpty()) {
                ItemContainer { LxEmptyState("搜索 LX 音源", "选择平台并输入关键词，结果可直接试听或加入 SPW 曲库。", LxGlyph.Search) }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("曲目", color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub, modifier = Modifier.weight(1f))
                    LxButton("全选", session::selectAllSearch, enabled = state.searchResults.isNotEmpty())
                }
                LxDivider()
                state.searchResults.forEachIndexed { index, track ->
                    if (index > 0) LxDivider()
                    LxTrackRow(track, track.id in state.selectedSearchIds, { session.toggleSearch(track.id) }, track.qualityMap().keySet().joinToString(" / "))
                }
            }
        }

    }
}

@Composable
private fun LxTrackRow(track: TrackRecord, selected: Boolean, select: () -> Unit, trailing: String) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = select).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LxSelectionMark(selected)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(track.title(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(track.artist(), track.album(), formatDuration(track.durationMs()), CatalogPlatforms.displayName(track.platform()))
                    .filter { it.isNotBlank() }.joinToString(" · "),
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(trailing, color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 190.dp))
    }
}

@Composable
private fun LxPlaylistPage(session: LxWorkspaceSession) {
    val state = session.state
    val visible = session.filteredPlaylists()
    LxPageLayout(state.playlistStatus, state.playlistStatus.startsWith("操作失败")) {
        LxSectionTitle("导入歌单", "LX Music 数据库、导出文件、平台分享链接和文本歌单均可写入原生曲库。")
        LxActionRow {
            LxButton("导入 LX Music 全部歌单", session::importDatabasePlaylists, primary = true, glyph = LxGlyph.Plus, enabled = !state.playlistBusy)
            LxButton("导入 .lxmc / .json", session::choosePlaylistFile, glyph = LxGlyph.Folder, enabled = !state.playlistBusy)
            LxButton("导入平台歌单", { state.platformPlaylistDialog = true }, glyph = LxGlyph.Playlist, enabled = !state.playlistBusy)
            LxButton("导入文本歌单", { state.textPlaylistDialog = true }, glyph = LxGlyph.Playlist, enabled = !state.playlistBusy)
        }
        LxTextInput("筛选歌单", state.playlistFilter, { state.playlistFilter = it }, "按歌单名称或说明筛选")
        LxActionRow {
            LxTag("已选 ${state.selectedPlaylistIds.size} 个", accent = state.selectedPlaylistIds.isNotEmpty())
            LxButton("播放选中歌单", session::playSelectedPlaylist, primary = true, glyph = LxGlyph.Play,
                enabled = state.selectedPlaylistIds.isNotEmpty() && !state.playlistBusy)
            LxButton("下载选中歌单", session::downloadSelectedPlaylist, glyph = LxGlyph.Download,
                enabled = state.selectedPlaylistIds.isNotEmpty() && !state.playlistBusy)
            LxButton("移除选中映射", session::requestRemoveSelectedPlaylists, glyph = LxGlyph.Trash,
                enabled = state.selectedPlaylistIds.isNotEmpty() && !state.playlistBusy)
            LxButton("全选当前", session::selectVisiblePlaylists, glyph = LxGlyph.Check,
                enabled = visible.isNotEmpty() && !state.playlistBusy)
            LxButton("清除选择", session::clearPlaylistSelection, glyph = LxGlyph.Exit,
                enabled = state.selectedPlaylistIds.isNotEmpty() && !state.playlistBusy)
        }

        val summary = when {
            state.playlists.isEmpty() -> "尚无已导入歌单"
            visible.size != state.playlists.size -> "匹配 ${visible.size} / ${state.playlists.size} 个歌单"
            state.selectedPlaylistIds.isEmpty() -> "共 ${visible.size} 个歌单"
            else -> "共 ${visible.size} 个歌单，已选择 ${state.selectedPlaylistIds.size} 个"
        }
        LxSectionTitle("已映射歌单", summary)
        LxSection {
            if (visible.isEmpty()) {
                if (state.playlists.isEmpty()) {
                    ItemContainer { LxEmptyState("导入 LX 歌单", "歌单会出现在 SPW 原生曲库中，可整张播放或下载。", LxGlyph.Playlist) }
                } else {
                    ItemContainer { LxEmptyState("没有匹配歌单", "调整筛选关键词，或清除筛选后查看全部歌单。", LxGlyph.Search) }
                }
            } else {
                visible.forEachIndexed { index, playlist ->
                    if (index > 0) LxDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable { session.openPlaylistDetail(playlist) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.clickable { session.togglePlaylistSelection(playlist.id()) }) {
                            LxSelectionMark(playlist.id() in state.selectedPlaylistIds)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(playlist.name(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(playlist.description().ifBlank { "LX 音源歌单" }, color = SaltTheme.colors.subText,
                                style = SaltTheme.textStyles.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text("${playlist.trackIds().size} 首", color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub)
                        LxButton("播放", { session.playPlaylist(playlist) }, glyph = LxGlyph.Play,
                            enabled = !state.playlistBusy)
                    }
                }
            }
        }
    }
}


@Composable
private fun LxDownloadPage(session: LxWorkspaceSession) {
    val state = session.state
    LxPageLayout(state.downloadStatus, false) {
        LxSectionTitle("下载队列", state.downloadStatus)
        LxActionRow {
            LxButton("打开目录", session::openDownloadDirectory, glyph = LxGlyph.Folder)
            LxButton("选择目录", session::chooseDownloadDirectory, glyph = LxGlyph.Plus)
            LxTag("已选 ${state.selectedDownloadIds.size} 个", accent = state.selectedDownloadIds.isNotEmpty())
            LxButton("取消选中", session::cancelSelectedDownloads, glyph = LxGlyph.Stop,
                enabled = state.selectedDownloadIds.isNotEmpty())
            LxButton("重试选中", session::retrySelectedDownloads, glyph = LxGlyph.Retry,
                enabled = state.selectedDownloadIds.isNotEmpty())
            LxButton("清理已结束任务", session::clearFinishedDownloads, glyph = LxGlyph.Trash)
        }
        ItemContainer {
            LxTextInput(
                "下载文件名模板",
                state.downloadNamePattern,
                state::updateDownloadNamePattern,
                "{artist} - {title}",
            )
            Text(
                "变量：{artist}、{title}、{album}、{quality}、{platform}、{source}。文件名中的非法路径字符会自动替换。",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub,
            )
        }
        LxSection {
            if (state.downloads.isEmpty()) {
                ItemContainer { LxEmptyState("暂无下载任务", "从搜索、歌单或曲库页面创建下载后，进度会显示在这里。", LxGlyph.Download) }
            } else {
                state.downloads.forEachIndexed { index, task ->
                    if (index > 0) LxDivider()
                    val selected = task.id in state.selectedDownloadIds
                    Column(
                        Modifier.fillMaxWidth().clickable {
                            state.selectedDownloadIds = toggle(state.selectedDownloadIds, task.id)
                        }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            LxSelectionMark(selected)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(task.title.ifBlank { task.filePath.substringAfterLast('/') })
                                Text(
                                    listOf(task.artist, task.quality, downloadStatusLabel(task.status))
                                        .filter { it.isNotBlank() }.joinToString(" · "),
                                    color = SaltTheme.colors.subText,
                                    style = SaltTheme.textStyles.sub,
                                )
                            }
                            Text(
                                if (task.progress >= 0) "${(task.progress * 100).toInt()}%" else formatBytes(task.downloaded),
                                color = if (task.status == DownloadTask.Status.FAILED) SaltTheme.colors.error else SaltTheme.colors.subText,
                                style = SaltTheme.textStyles.sub,
                            )
                        }
                        LxProgress(
                            task.progress,
                            task.status == DownloadTask.Status.RUNNING && task.progress < 0,
                            Modifier.fillMaxWidth(),
                        )
                        if (task.filePath.isNotBlank()) {
                            Text(task.filePath, color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (task.error.isNotBlank()) LxStatus(task.error, error = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun LxLibraryPage(session: LxWorkspaceSession) {
    val state = session.state
    val visible = state.visibleLibraryTracks()
    val statusError = state.libraryStatus.startsWith("操作失败") ||
        state.libraryStatus.startsWith("同步映射失败") ||
        state.libraryStatus.startsWith("移除映射失败") ||
        state.libraryStatus.startsWith("清空映射失败")
    LxPageLayout(state.libraryStatus, statusError) {
        LxSectionTitle("曲库映射", state.libraryStatus)
        LxTextInput("筛选曲目", state.libraryFilter, { state.libraryFilter = it }, "曲名、歌手或专辑")
        LxSelect(
            "存储来源",
            state.librarySourceFilter,
            listOf("全部来源" to "all", "远端映射" to "remote", "本地下载" to "local"),
        ) { state.librarySourceFilter = it }
        LxActionRow {
            LxTag("已选 ${state.selectedLibraryIds.size} 首", accent = state.selectedLibraryIds.isNotEmpty())
            LxButton("立即同步", session::syncLibrary, primary = true, glyph = LxGlyph.Refresh,
                enabled = !state.libraryBusy)
            LxButton("播放选中", session::playSelectedLibrary, glyph = LxGlyph.Play,
                enabled = state.selectedLibraryIds.isNotEmpty() && !state.libraryBusy)
            LxButton("移除选中", session::requestRemoveSelectedLibrary, glyph = LxGlyph.Trash,
                enabled = state.selectedLibraryIds.isNotEmpty() && !state.libraryBusy)
            LxButton("清空全部映射", session::requestClearAllMappings, glyph = LxGlyph.Stop,
                enabled = !state.libraryBusy)
        }
        LxSectionTitle("映射曲目", "显示 ${visible.size} 首，共 ${state.libraryTracks.size} 首")
        LxSection {
            if (visible.isEmpty()) {
                ItemContainer { LxEmptyState("暂无匹配曲目", "导入搜索、歌单或完成下载后，曲目会出现在这里。", LxGlyph.Library) }
            } else {
                visible.forEachIndexed { index, track ->
                    if (index > 0) LxDivider()
                    LxTrackRow(
                        track,
                        track.id in state.selectedLibraryIds,
                        { state.selectedLibraryIds = toggle(state.selectedLibraryIds, track.id) },
                        if (track.locallyStored()) "本地下载" else "远端映射",
                    )
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun LxPlaylistDetailDialog(session: LxWorkspaceSession) {
    val state = session.state
    val detail = state.playlistDetail ?: return
    BasicDialog(onDismissRequest = session::closePlaylistDetail) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(detail.playlist.name(), style = SaltTheme.textStyles.largeTitle,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        detail.playlist.description().ifBlank { "LX 音源歌单" },
                        color = SaltTheme.colors.subText,
                        style = SaltTheme.textStyles.sub,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                LxTag("${detail.tracks.size} 首", accent = true)
            }
            LxActionRow {
                LxButton("播放整张", { session.playPlaylist(detail.playlist) }, primary = true,
                    glyph = LxGlyph.Play, enabled = detail.tracks.isNotEmpty() && !state.playlistBusy)
                LxButton("下载整张", { session.downloadPlaylist(detail.playlist) },
                    glyph = LxGlyph.Download, enabled = detail.tracks.isNotEmpty() && !state.playlistBusy)
            }
            LxSectionTitle("歌单曲目", "单曲操作只影响当前歌单、原生曲库与下载队列")
            Box(Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 360.dp)) {
                LxSection {
                    if (detail.tracks.isEmpty()) {
                        ItemContainer {
                            LxEmptyState("歌单暂无曲目", "该歌单的曲目映射已被移除或尚未成功导入。", LxGlyph.Playlist)
                        }
                    } else {
                        LxScroll(Modifier.fillMaxSize()) {
                            detail.tracks.forEachIndexed { index, track ->
                                if (index > 0) LxDivider()
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(track.title(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            listOf(track.artist(), formatDuration(track.durationMs()))
                                                .filter { it.isNotBlank() }.joinToString(" · "),
                                            color = SaltTheme.colors.subText,
                                            style = SaltTheme.textStyles.sub,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (track.locallyStored()) LxTag("本地")
                                    LxButton("播放", { session.playPlaylistTrack(detail.playlist, track.id()) },
                                        primary = true, enabled = !state.playlistBusy)
                                    LxButton("下载", { session.downloadPlaylistTrack(track) },
                                        glyph = LxGlyph.Download, enabled = !state.playlistBusy)
                                    LxButton("移除", { session.requestRemovePlaylistTrack(detail.playlist, track) },
                                        glyph = LxGlyph.Trash, destructive = true, enabled = !state.playlistBusy)
                                }
                            }
                        }
                    }
                }
            }
            LxStatus(state.playlistStatus, state.playlistStatus.startsWith("操作失败"))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                LxButton("关闭", session::closePlaylistDetail)
            }
        }
    }
}

@Composable
private fun LxConfirmDialog(request: ConfirmRequest, dismiss: () -> Unit) {
    BasicDialog(onDismissRequest = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(request.title, style = SaltTheme.textStyles.largeTitle)
            Text(request.message, color = SaltTheme.colors.subText)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                LxButton("取消", dismiss)
                LxButton(request.confirmText, {
                    dismiss()
                    request.action()
                }, primary = true, destructive = request.destructive)
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun LxPlatformPlaylistDialog(session: LxWorkspaceSession) {
    var platform by remember { mutableStateOf("auto") }
    var link by remember { mutableStateOf("") }
    fun close() { session.state.platformPlaylistDialog = false }
    BasicDialog(onDismissRequest = ::close) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("导入平台歌单", style = SaltTheme.textStyles.largeTitle)
            Text(
                "粘贴 LX Music 支持的平台分享文案、分享链接或歌单 ID。选择自动识别时按链接域名判断平台。",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub,
            )
            LxSelect(
                "歌单平台",
                platform,
                listOf(
                    "自动识别" to "auto", "网易云音乐" to "wy", "QQ 音乐" to "tx",
                    "酷我音乐" to "kw",
                    "酷狗音乐" to "kg", "咪咕音乐" to "mg",
                ),
            ) { platform = it }
            LxTextInput("分享链接或歌单 ID", link, { link = it }, "粘贴歌单分享链接，或直接填写歌单 ID")
            Text(
                "支持各平台移动版、桌面版和短链接。酷狗支持精选集、collection_ 与 id_ 标识；网易云私人歌单可在链接后追加 ###MUSIC_U token。",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                LxButton("取消", ::close)
                LxButton("开始导入", {
                    close()
                    session.importPlatformPlaylist(platform, link)
                }, primary = true, enabled = link.isNotBlank())
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun LxTextPlaylistDialog(session: LxWorkspaceSession) {
    var name by remember { mutableStateOf("文本歌单") }
    var platform by remember { mutableStateOf("auto") }
    var content by remember { mutableStateOf("") }
    fun close() { session.state.textPlaylistDialog = false }
    BasicDialog(onDismissRequest = ::close) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("导入文本歌单", style = SaltTheme.textStyles.largeTitle)
            Text("每行一首，可写“歌名 - 歌手”；空行与 # 开头行会忽略。", color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub)
            LxTextInput("歌单名称", name, { name = it })
            LxSelect(
                "搜索平台",
                platform,
                listOf("网易云音乐" to "wy", "QQ 音乐" to "tx", "酷我音乐" to "kw", "酷狗音乐" to "kg", "咪咕音乐" to "mg"),
            ) { platform = it }
            BasicTextField(
                value = content,
                onValueChange = { content = it },
                modifier = Modifier.fillMaxWidth().height(220.dp).clip(SaltTheme.shapes.medium)
                    .background(SaltTheme.colors.subBackground).padding(12.dp),
                textStyle = SaltTheme.textStyles.main.copy(color = SaltTheme.colors.text),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                LxButton("取消", ::close)
                LxButton("开始导入", {
                    close()
                    session.importTextPlaylist(name, when (platform) {
                        "wy" -> "网易云音乐"
                        "tx" -> "QQ 音乐"
                        "kw" -> "酷我音乐"
                        "kg" -> "酷狗音乐"
                        "mg" -> "咪咕音乐"
                        else -> "网易云音乐"
                    }, content)
                }, primary = true, enabled = content.isNotBlank())
            }
        }
    }
}
