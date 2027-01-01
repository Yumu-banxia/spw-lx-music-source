@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.lxs4spw.lx.ui.host

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lxs4spw.lx.download.DownloadTask
import com.lxs4spw.lx.library.CatalogPlatforms
import com.lxs4spw.lx.library.ImportTargetPlanner
import com.lxs4spw.lx.library.PlaylistRecord
import com.lxs4spw.lx.library.TrackRecord
import com.moriafly.salt.ui.ItemContainer
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.dialog.BasicDialog
import com.moriafly.salt.ui.material.GlassEffect
import com.moriafly.salt.ui.popup.PopupActionMenu
import com.moriafly.salt.ui.popup.PopupMenuDefaults
import com.moriafly.salt.ui.popup.popupMenuAnchor
import com.moriafly.salt.ui.popup.rememberPopupMenuAnchor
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
    state.importTargetRequest?.let { LxImportTargetDialog(session, it) }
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

        LxSectionTitle("LX 协议基线", state.compatibilityStatus)
        LxSection {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(state.compatibilityStatus, Modifier.weight(1f), color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }

        val updateLog = state.sourceUpdateLog
        if (!updateLog.isNullOrBlank()) {
            LxSectionTitle("音源更新提示", state.sourceUpdateName.ifBlank { "当前音源" })
            LxSection {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(updateLog, style = SaltTheme.textStyles.sub)
                    LxActionRow {
                        if (!state.sourceUpdateUrl.isNullOrBlank()) {
                            LxButton("打开更新页面", session::openSourceUpdatePage, primary = true,
                                glyph = LxGlyph.Download)
                        }
                        LxButton("关闭提示", session::dismissSourceUpdate, glyph = LxGlyph.Exit)
                    }
                }
            }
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
                LxEmptyState("尚未载入音源", "完成上方配置后可查看平台与音质能力。", LxGlyph.Music)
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
    val statusError = state.searchStatus.startsWith("操作失败") ||
        state.searchStatus.startsWith("试听失败") ||
        state.searchStatus.startsWith("下载失败") ||
        state.searchStatus.startsWith("导入歌单失败")
    LxPageLayout(state.searchStatus, statusError) {
        LxTextInput("搜索关键词", state.searchQuery, { state.searchQuery = it }, "歌曲名、歌手或组合关键词")

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 760.dp
            val platformOptions = listOf(
                "酷我音乐" to "kw", "酷狗音乐" to "kg", "QQ 音乐" to "tx",
                "网易云音乐" to "wy", "咪咕音乐" to "mg",
            )
            val qualityOptions = listOf(
                "自动选择最高" to "auto", "标准 128k" to "128k", "较高 320k" to "320k",
                "无损 FLAC" to "flac", "高解析 FLAC 24bit" to "flac24bit",
            )
            if (compact) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LxSelect("平台", state.searchPlatform, platformOptions, Modifier.fillMaxWidth()) {
                        state.searchPlatform = it
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LxSelect("数量", state.searchLimit.toString(),
                            listOf("10 首" to "10", "20 首" to "20", "30 首" to "30", "50 首" to "50"),
                            Modifier.weight(1f)) { state.searchLimit = it.toIntOrNull() ?: 20 }
                        LxSelect("下载音质", state.searchQuality, qualityOptions, Modifier.weight(1f)) {
                            state.searchQuality = it
                        }
                    }
                    LxButton("搜索", session::search, modifier = Modifier.fillMaxWidth().heightIn(min = SaltTheme.dimens.item),
                        primary = true, glyph = LxGlyph.Search, enabled = !state.searchBusy)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                    LxSelect("平台", state.searchPlatform, platformOptions, Modifier.width(248.dp)) {
                        state.searchPlatform = it
                    }
                    LxSelect("数量", state.searchLimit.toString(),
                        listOf("10 首" to "10", "20 首" to "20", "30 首" to "30", "50 首" to "50"),
                        Modifier.width(132.dp)) {
                        state.searchLimit = it.toIntOrNull() ?: 20
                    }
                    LxSelect("下载音质", state.searchQuality, qualityOptions, Modifier.width(210.dp)) {
                        state.searchQuality = it
                    }
                    LxButton("搜索", session::search,
                        modifier = Modifier.width(112.dp),
                        primary = true, glyph = LxGlyph.Search, enabled = !state.searchBusy)
                }
            }
        }

        LxActionRow {
            LxSelectionCount(state.selectedSearchIds.size, "首")
            LxButton("全选结果", session::selectAllSearch, glyph = LxGlyph.Check,
                enabled = state.searchResults.isNotEmpty() && !state.searchBusy)
            LxButton("取消全选", session::clearSearchSelection, glyph = LxGlyph.Exit,
                enabled = state.selectedSearchIds.isNotEmpty() && !state.searchBusy)
            LxButton("试听选中", session::playSearchSelection, glyph = LxGlyph.Play,
                enabled = state.selectedSearchIds.isNotEmpty() && !state.searchBusy)
            LxButton("导入曲库", session::importSearchSelection, glyph = LxGlyph.Plus,
                enabled = state.selectedSearchIds.isNotEmpty() && !state.searchBusy)
            LxButton("下载选中", session::downloadSearchSelection, glyph = LxGlyph.Download,
                enabled = state.selectedSearchIds.isNotEmpty() && !state.searchBusy)
        }

        LxSectionTitle("搜索结果", if (state.searchResults.isEmpty()) "完成搜索后在此选择曲目" else "已选择 ${state.selectedSearchIds.size} / ${state.searchResults.size} 首")
        LxSection {
            if (state.searchResults.isEmpty()) {
                LxEmptyState("搜索 LX 音源", "选择平台并输入关键词，结果可直接试听或加入 SPW 曲库。", LxGlyph.Search)
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("曲目", color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub, modifier = Modifier.weight(1f))
                    Text("按住拖动可连续多选", color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub)
                }
                LxDivider()
                LxSelectableList(
                    ids = state.searchResults.map { it.id() },
                    selection = state.selectedSearchIds,
                    onSelectionChange = { state.selectedSearchIds = it },
                ) {
                    state.searchResults.forEachIndexed { index, track ->
                        if (index > 0) LxDivider()
                        Box(Modifier.dragSelectableRow(index)) { LxSearchTrackRow(session, track) }
                    }
                }
            }
        }
    }
}

private fun downloadQualityName(quality: String): String = when (quality) {
    "auto" -> "自动选择最高"
    "128k" -> "128k"
    "320k" -> "320k"
    "flac" -> "FLAC"
    "flac24bit" -> "FLAC 24bit"
    else -> quality
}

private fun downloadActionLabel(quality: String): String = "下载 ${downloadQualityName(quality)}"

@Composable
private fun solidPopupMenuStyle() = PopupMenuDefaults.style(
    glassEffect = GlassEffect.Solid(SaltTheme.colors.popup, SaltTheme.colors.popup),
    containerColor = SaltTheme.colors.popup,
    tintColor = Color.Transparent,
    backdropColor = Color.Transparent,
)

@Composable
private fun LxSearchTrackRow(session: LxWorkspaceSession, track: TrackRecord) {
    val state = session.state
    val selected = track.id() in state.selectedSearchIds
    val active = track.id() == state.searchActiveTrackId
    val focused = track.id() == state.searchFocusedTrackId
    val alreadyMapped = track.id() in state.searchImportedIds
    val hasQuality = track.qualityMap().entrySet().isNotEmpty()
    val anchor = rememberPopupMenuAnchor()
    var menuOpen by remember(track.id()) { mutableStateOf(false) }
    var hovered by remember(track.id()) { mutableStateOf(false) }
    val background = when {
        active -> SaltTheme.colors.highlight.copy(alpha = .14f)
        focused -> SaltTheme.colors.highlight.copy(alpha = .07f)
        else -> Color.Transparent
    }

    Box(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().background(background)
                .popupMenuAnchor(anchor)
                .onPointerEvent(PointerEventType.Press) { event ->
                    if (event.buttons.isSecondaryPressed) {
                        event.changes.forEach { it.consume() }
                        anchor.open { menuOpen = true }
                    } else {
                        session.focusSearchTrack(track.id())
                    }
                }
                .onPointerEvent(PointerEventType.Enter) { hovered = true }
                .onPointerEvent(PointerEventType.Exit) { hovered = false },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.clickable { session.toggleSearch(track.id()) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                LxSelectionMark(selected)
            }
            Row(
                modifier = Modifier.weight(1f)
                    .combinedClickable(
                        onClick = { session.focusSearchTrack(track.id()) },
                        onDoubleClick = { session.playSearchTrack(track) },
                    )
                    .padding(start = 2.dp, end = 10.dp, top = 11.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        track.qualityMap().keySet().joinToString(" / "),
                        color = SaltTheme.colors.subText,
                        style = SaltTheme.textStyles.sub,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 190.dp),
                    )
                    if (active) LxTag("试听中", accent = true)
                    if (hovered || active) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape)
                                .background(SaltTheme.colors.highlight.copy(alpha = .16f))
                                .clickable(enabled = !state.searchBusy) { session.playSearchTrack(track) },
                            contentAlignment = Alignment.Center,
                        ) {
                            LxGlyphIcon(LxGlyph.Play, SaltTheme.colors.highlight, Modifier.size(15.dp))
                        }
                    }
                }
            }
        }

        PopupActionMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            modifier = Modifier.widthIn(min = 236.dp, max = 320.dp),
            anchor = anchor,
            style = solidPopupMenuStyle(),
        ) {
            item(text = { Text("试听 / 播放") }, enabled = !state.searchBusy,
                onClick = { session.playSearchTrack(track) })
            item(text = { Text(if (hasQuality) downloadActionLabel(state.searchQuality) else "下载，无可用音质") },
                enabled = hasQuality && !state.searchBusy,
                onClick = { session.downloadSearchTrack(track) })
            item(text = { Text(if (alreadyMapped) "加入其他歌单" else "加入歌单") },
                enabled = !state.searchBusy,
                onClick = { session.importSearchTrack(track) })
            divider()
            item(text = { Text("复制曲名") }, onClick = { session.copySearchTitle(track) })
            item(text = { Text("复制歌手") }, enabled = track.artist().isNotBlank(),
                onClick = { session.copySearchArtist(track) })

            if (selected) {
                val count = state.selectedSearchIds.size
                divider()
                item(text = { Text("试听选中 $count 首") }, enabled = !state.searchBusy,
                    onClick = session::playSearchSelection)
                item(text = { Text("导入选中 $count 首到歌单") }, enabled = !state.searchBusy,
                    onClick = session::importSearchSelection)
                item(text = { Text("下载选中 $count 首，${downloadQualityName(state.searchQuality)}") }, enabled = !state.searchBusy,
                    onClick = session::downloadSearchSelection)
            }
        }
    }
}

@Composable
private fun LxTrackRow(
    session: LxWorkspaceSession,
    track: TrackRecord,
    selected: Boolean,
    select: () -> Unit,
    trailing: String,
) {
    val state = session.state
    val anchor = rememberPopupMenuAnchor()
    var menuOpen by remember(track.id()) { mutableStateOf(false) }
    val hasQuality = track.qualityMap().entrySet().isNotEmpty()

    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .popupMenuAnchor(anchor)
                .onPointerEvent(PointerEventType.Press) { event ->
                    if (event.buttons.isSecondaryPressed) {
                        event.changes.forEach { it.consume() }
                        anchor.open { menuOpen = true }
                    }
                }
                .clickable(onClick = select)
                .padding(horizontal = 14.dp, vertical = 11.dp),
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

        PopupActionMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            modifier = Modifier.widthIn(min = 236.dp, max = 320.dp),
            anchor = anchor,
            style = solidPopupMenuStyle(),
        ) {
            item(text = { Text("试听 / 播放") }, enabled = !state.libraryBusy,
                onClick = { session.playLibraryTrack(track) })
            item(
                text = {
                    Text(when {
                        track.locallyStored() -> "已下载到本地"
                        hasQuality -> downloadActionLabel(state.searchQuality)
                        else -> "下载，无可用音质"
                    })
                },
                enabled = !track.locallyStored() && hasQuality && !state.libraryBusy,
                onClick = { session.downloadLibraryTrack(track) },
            )
            divider()
            item(text = { Text("复制曲名") }, onClick = { session.copyLibraryTitle(track) })
            item(text = { Text("复制歌手") }, enabled = track.artist().isNotBlank(),
                onClick = { session.copyLibraryArtist(track) })
            item(text = { Text("移除单曲映射") }, enabled = !state.libraryBusy,
                onClick = { session.requestRemoveLibraryTrack(track) })

            if (selected) {
                val count = state.selectedLibraryIds.size
                divider()
                item(text = { Text("播放选中 $count 首") }, enabled = !state.libraryBusy,
                    onClick = session::playSelectedLibrary)
                item(text = { Text("移除选中 $count 首映射") }, enabled = !state.libraryBusy,
                    onClick = session::requestRemoveSelectedLibrary)
            }
        }
    }
}
@Composable
private fun LxPlaylistPage(session: LxWorkspaceSession) {
    val state = session.state
    val visible = session.filteredPlaylists()
    val statusError = state.playlistStatus.startsWith("操作失败") ||
        state.playlistStatus.startsWith("平台歌单读取失败") ||
        state.playlistStatus.startsWith("导入歌单失败")
    LxPageLayout(state.playlistStatus, statusError) {
        LxSectionTitle("导入歌单", "LX Music 数据库、导出文件、平台分享链接和文本歌单均可写入原生曲库。")
        LxActionRow {
            LxButton("导入 LX Music 全部歌单", session::importDatabasePlaylists, primary = true, glyph = LxGlyph.Plus, enabled = !state.playlistBusy)
            LxButton("导入 .lxmc / .json", session::choosePlaylistFile, glyph = LxGlyph.Folder, enabled = !state.playlistBusy)
            LxButton("导入平台歌单", { state.platformPlaylistDialog = true }, glyph = LxGlyph.Playlist, enabled = !state.playlistBusy)
            LxButton("导入文本歌单", { state.textPlaylistDialog = true }, glyph = LxGlyph.Playlist, enabled = !state.playlistBusy)
        }
        LxTextInput("筛选歌单", state.playlistFilter, { state.playlistFilter = it }, "按歌单名称或说明筛选")
        LxActionRow {
            LxSelectionCount(state.selectedPlaylistIds.size, "个")
            LxButton("全选当前", session::selectVisiblePlaylists, glyph = LxGlyph.Check,
                enabled = visible.isNotEmpty() && !state.playlistBusy)
            LxButton("取消全选", session::clearPlaylistSelection, glyph = LxGlyph.Exit,
                enabled = state.selectedPlaylistIds.isNotEmpty() && !state.playlistBusy)
            LxButton("播放选中歌单", session::playSelectedPlaylist, primary = true, glyph = LxGlyph.Play,
                enabled = state.selectedPlaylistIds.isNotEmpty() && !state.playlistBusy)
            LxButton("下载选中歌单", session::downloadSelectedPlaylist, glyph = LxGlyph.Download,
                enabled = state.selectedPlaylistIds.isNotEmpty() && !state.playlistBusy)
            LxButton("移除选中映射", session::requestRemoveSelectedPlaylists, glyph = LxGlyph.Trash,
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
                    LxEmptyState("导入 LX 歌单", "歌单会出现在 SPW 原生曲库中，可整张播放或下载。", LxGlyph.Playlist)
                } else {
                    LxEmptyState("没有匹配歌单", "调整筛选关键词，或清除筛选后查看全部歌单。", LxGlyph.Search)
                }
            } else {
                LxSelectableList(
                    ids = visible.map { it.id() },
                    selection = state.selectedPlaylistIds,
                    onSelectionChange = { state.selectedPlaylistIds = it },
                ) {
                    visible.forEachIndexed { index, playlist ->
                        if (index > 0) LxDivider()
                        Box(Modifier.dragSelectableRow(index)) {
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
    }
}


@Composable
private fun LxDownloadPage(session: LxWorkspaceSession) {
    val state = session.state
    LxPageLayout(state.downloadStatus, false) {
        LxSectionTitle("下载队列", state.downloadStatus)
        LxActionRow {
            LxSelectionCount(state.selectedDownloadIds.size, "个")
            LxButton("全选任务", session::selectAllDownloads, glyph = LxGlyph.Check,
                enabled = state.downloads.isNotEmpty())
            LxButton("取消全选", session::clearDownloadSelection, glyph = LxGlyph.Exit,
                enabled = state.selectedDownloadIds.isNotEmpty())
            LxButton("取消下载任务", session::cancelSelectedDownloads, glyph = LxGlyph.Stop,
                enabled = state.selectedDownloadIds.isNotEmpty())
            LxButton("重试选中", session::retrySelectedDownloads, glyph = LxGlyph.Retry,
                enabled = state.selectedDownloadIds.isNotEmpty())
            LxButton("清理已结束任务", session::clearFinishedDownloads, glyph = LxGlyph.Trash)
        }
        LxSectionTitle("下载设置", "保存目录与文件名规则")
        LxActionRow {
            LxButton("打开目录", session::openDownloadDirectory, glyph = LxGlyph.Folder)
            LxButton("选择目录", session::chooseDownloadDirectory, glyph = LxGlyph.Plus)
        }
        ItemContainer {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
        }
        LxSectionTitle("任务列表", "共 ${state.downloads.size} 个任务")
        LxSection {
            if (state.downloads.isEmpty()) {
                LxEmptyState("暂无下载任务", "从搜索、歌单或曲库页面创建下载后，进度会显示在这里。", LxGlyph.Download)
            } else {
                LxSelectableList(
                    ids = state.downloads.map { it.id },
                    selection = state.selectedDownloadIds,
                    onSelectionChange = { state.selectedDownloadIds = it },
                ) {
                    state.downloads.forEachIndexed { index, task ->
                        if (index > 0) LxDivider()
                        val selected = task.id in state.selectedDownloadIds
                        Box(Modifier.dragSelectableRow(index)) {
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
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val filters = listOf("全部来源" to "all", "远端映射" to "remote", "本地下载" to "local")
            if (maxWidth < 640.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LxTextInput("筛选曲目", state.libraryFilter, { state.libraryFilter = it }, "曲名、歌手或专辑")
                    LxSelect("存储来源", state.librarySourceFilter, filters) { state.librarySourceFilter = it }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                    LxTextInput("筛选曲目", state.libraryFilter, { state.libraryFilter = it }, "曲名、歌手或专辑",
                        Modifier.weight(1f))
                    LxSelect("存储来源", state.librarySourceFilter, filters, Modifier.width(220.dp)) {
                        state.librarySourceFilter = it
                    }
                }
            }
        }
        LxActionRow {
            LxSelectionCount(state.selectedLibraryIds.size, "首")
            LxButton("全选当前", session::selectVisibleLibrary, glyph = LxGlyph.Check,
                enabled = visible.isNotEmpty() && !state.libraryBusy)
            LxButton("取消全选", session::clearLibrarySelection, glyph = LxGlyph.Exit,
                enabled = state.selectedLibraryIds.isNotEmpty() && !state.libraryBusy)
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
                LxEmptyState("暂无匹配曲目", "导入搜索、歌单或完成下载后，曲目会出现在这里。", LxGlyph.Library)
            } else {
                LxSelectableList(
                    ids = visible.map { it.id() },
                    selection = state.selectedLibraryIds,
                    onSelectionChange = { state.selectedLibraryIds = it },
                ) {
                    visible.forEachIndexed { index, track ->
                        if (index > 0) LxDivider()
                        Box(Modifier.dragSelectableRow(index)) {
                            LxTrackRow(
                                session,
                                track,
                                track.id() in state.selectedLibraryIds,
                                { state.selectedLibraryIds = toggle(state.selectedLibraryIds, track.id()) },
                                if (track.locallyStored()) "本地下载" else "远端映射",
                            )
                        }
                    }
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
                        LxEmptyState("歌单暂无曲目", "该歌单的曲目映射已被移除或尚未成功导入。", LxGlyph.Playlist)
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
private fun LxImportTargetDialog(session: LxWorkspaceSession, request: ImportTargetRequest) {
    val state = session.state
    val trackIds = request.tracks.map { it.id() }
    val compatible = remember(request, state.playlists) {
        ImportTargetPlanner.compatibleTargets(state.playlists, trackIds)
    }
    val currentSearch = state.playlists.firstOrNull { it.id() == "search" }
    val searchAvailable = currentSearch == null || compatible.any { it.id() == "search" }
    val options = remember(request, compatible, searchAvailable) {
        buildList {
            compatible.forEach { add(it.name() to it.id()) }
            if (request.source == ImportTargetSource.SEARCH && searchAvailable &&
                none { it.second == "search" }) {
                add((currentSearch?.name() ?: request.suggestedName) to "search")
            }
            add("新建歌单" to NEW_IMPORT_TARGET)
        }
    }
    val fallbackTarget = defaultImportTarget(request, options)
    var targetId by remember(request, options) { mutableStateOf(fallbackTarget) }
    var newName by remember(request) { mutableStateOf(request.suggestedName) }

    BasicDialog(onDismissRequest = session::cancelImportTarget) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("导入到歌单", style = SaltTheme.textStyles.largeTitle)
            Text(
                "待导入 ${request.tracks.size} 首曲目。目标歌单只追加尚不存在的曲目，已有顺序保持不变。",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub,
            )
            LxSelect("目标歌单", targetId, options) { targetId = it }
            if (targetId == NEW_IMPORT_TARGET) {
                LxTextInput("新歌单名称", newName, { newName = it }, "输入新歌单名称")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                LxButton("取消", session::cancelImportTarget)
                LxButton(
                    "开始导入",
                    { session.confirmImportTarget(targetId, newName) },
                    primary = true,
                    enabled = targetId != NEW_IMPORT_TARGET || newName.isNotBlank(),
                )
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
