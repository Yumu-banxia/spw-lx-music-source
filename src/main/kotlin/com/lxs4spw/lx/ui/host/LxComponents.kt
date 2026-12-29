@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)
package com.lxs4spw.lx.ui.host

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moriafly.salt.ui.Button
import com.moriafly.salt.ui.ButtonAppearance
import com.moriafly.salt.ui.ButtonIntent
import com.moriafly.salt.ui.ControlSize
import com.moriafly.salt.ui.Item
import com.moriafly.salt.ui.ItemArrowType
import com.moriafly.salt.ui.ItemContainer
import com.moriafly.salt.ui.ItemDivider
import com.moriafly.salt.ui.ItemDropdown
import com.moriafly.salt.ui.ItemEdit
import com.moriafly.salt.ui.ProvideControlSize
import com.moriafly.salt.ui.RoundedColumn
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi
import com.moriafly.salt.ui.popup.PopupMenuItem

internal enum class LxGlyph { Music, Search, Playlist, Download, Library, Refresh, Exit, Check, Plus, Folder, Trash, Play, Stop, Retry }

@Composable
internal fun LxGlyphIcon(glyph: LxGlyph, color: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Canvas(modifier) {
        fun point(x: Float, y: Float) = Offset(size.width * x / 24f, size.height * y / 24f)
        val stroke = size.width / 14f
        fun line(x: Float, y: Float, xx: Float, yy: Float) =
            drawLine(color, point(x, y), point(xx, yy), stroke, StrokeCap.Round)

        when (glyph) {
            LxGlyph.Music -> {
                line(9f, 6f, 9f, 17f)
                line(9f, 6f, 18f, 4f)
                line(18f, 4f, 18f, 14f)
                drawCircle(color, size.width * .11f, point(6.5f, 17f))
                drawCircle(color, size.width * .11f, point(15.5f, 14f))
            }
            LxGlyph.Search -> {
                drawCircle(color, size.width * .27f, point(10f, 10f), style = Stroke(stroke))
                line(15f, 15f, 21f, 21f)
            }
            LxGlyph.Playlist -> {
                line(4f, 6f, 14f, 6f); line(4f, 11f, 13f, 11f); line(4f, 16f, 12f, 16f)
                drawCircle(color, size.width * .07f, point(17f, 17f)); line(17f, 17f, 17f, 8f); line(17f, 8f, 21f, 7f)
            }
            LxGlyph.Download -> {
                line(12f, 4f, 12f, 15f); line(7f, 11f, 12f, 16f); line(17f, 11f, 12f, 16f)
                line(5f, 20f, 19f, 20f)
            }
            LxGlyph.Library -> {
                line(5f, 5f, 5f, 19f); line(9f, 5f, 9f, 19f); line(13f, 5f, 17f, 19f); line(4f, 20f, 20f, 20f)
            }
            LxGlyph.Refresh -> {
                drawArc(color, 40f, 290f, false, point(4f, 4f),
                    Size(size.width * 16f / 24f, size.height * 16f / 24f), style = Stroke(stroke, cap = StrokeCap.Round))
                line(20f, 3f, 20f, 9f); line(20f, 9f, 14f, 9f)
            }
            LxGlyph.Exit -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
            LxGlyph.Check -> { line(5f, 12f, 10f, 17f); line(10f, 17f, 20f, 6f) }
            LxGlyph.Plus -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
            LxGlyph.Folder -> {
                line(3f, 7f, 10f, 7f); line(10f, 7f, 12f, 9f); line(12f, 9f, 21f, 9f)
                line(3f, 7f, 3f, 19f); line(3f, 19f, 21f, 19f); line(21f, 19f, 21f, 9f)
            }
            LxGlyph.Trash -> {
                line(5f, 7f, 19f, 7f); line(9f, 4f, 15f, 4f); line(7f, 7f, 8f, 20f)
                line(17f, 7f, 16f, 20f); line(8f, 20f, 16f, 20f); line(8f, 11f, 8f, 17f); line(16f, 11f, 16f, 17f)
            }
            LxGlyph.Play -> {
                line(8f, 5f, 19f, 12f); line(19f, 12f, 8f, 19f); line(8f, 19f, 8f, 5f)
            }
            LxGlyph.Stop -> { line(7f, 7f, 17f, 17f); line(17f, 7f, 7f, 17f) }
            LxGlyph.Retry -> {
                drawArc(color, -60f, 280f, false, point(4f, 4f),
                    Size(size.width * 16f / 24f, size.height * 16f / 24f), style = Stroke(stroke, cap = StrokeCap.Round))
                line(20f, 4f, 20f, 10f); line(20f, 10f, 14f, 10f)
            }
        }
    }
}

@Composable
internal fun LxTabs(labels: List<String>, selected: Int, select: (Int) -> Unit, modifier: Modifier = Modifier) {
    val bounds = remember(labels) { mutableStateMapOf<Int, Pair<Float, Int>>() }
    val density = LocalDensity.current
    val selectedBounds = bounds[selected]
    val left by animateDpAsState(with(density) { (selectedBounds?.first ?: 0f).toDp() }, tween(240), label = "lx tab x")
    val width by animateDpAsState(with(density) { (selectedBounds?.second ?: 0).toDp() }, tween(240), label = "lx tab width")
    Box(modifier.horizontalScroll(rememberScrollState())) {
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            labels.forEachIndexed { index, label ->
                val active = selected == index
                val color by animateColorAsState(
                    if (active) SaltTheme.colors.text else SaltTheme.colors.subText,
                    tween(150), label = "lx tab ink"
                )
                Box(
                    Modifier.onGloballyPositioned { coordinates ->
                        val value = coordinates.positionInParent().x to coordinates.size.width
                        if (bounds[index] != value) bounds[index] = value
                    }.clip(SaltTheme.shapes.medium)
                        .selectable(active, role = Role.Tab) { select(index) }
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Text(label, color = color, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
        Box(Modifier.align(Alignment.BottomStart).padding(start = left).width(width).height(2.dp).background(SaltTheme.colors.highlight))
    }
}

@Composable
internal fun LxSection(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    RoundedColumn(modifier, paddingValues = PaddingValues(0.dp), content = content)
}

@Composable
internal fun LxSectionTitle(text: String, summary: String? = null) {
    ItemContainer {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(text, color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub)
            if (!summary.isNullOrBlank()) Text(summary, color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub)
        }
    }
}

@Composable
internal fun LxDivider() {
    ItemDivider(Modifier.padding(vertical = 2.dp), startIndent = 0.dp)
}

@Composable
internal fun LxTag(text: String, accent: Boolean = false) {
    val color = if (accent) SaltTheme.colors.highlight else SaltTheme.colors.subText
    Box(
        Modifier.clip(CircleShape).background(color.copy(alpha = .12f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = color, style = SaltTheme.textStyles.sub, maxLines = 1)
    }
}

@Composable
internal fun LxScroll(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    val scrollbar = LocalScrollbarStyle.current.copy(
        unhoverColor = SaltTheme.colors.subText.copy(alpha = .25f),
        hoverColor = SaltTheme.colors.subText.copy(alpha = .65f),
        hoverDurationMillis = 160,
    )
    Box(modifier) {
        CompositionLocalProvider(LocalScrollbarStyle provides scrollbar) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content,
            )
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
internal fun LxTextInput(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    hint: String = "",
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub)
        RoundedColumn(paddingValues = PaddingValues(0.dp)) {
            ItemEdit(text = value, onChange = onChange, hint = hint, modifier = Modifier.fillMaxWidth())
        }
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
internal fun LxSelect(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit,
) {
    val selectedLabel = options.firstOrNull { it.second == value }?.first ?: value
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub)
        RoundedColumn(paddingValues = PaddingValues(0.dp)) {
            ItemDropdown(text = selectedLabel, value = "", modifier = Modifier.fillMaxWidth()) {
                options.forEach { (title, key) ->
                    PopupMenuItem(
                        onClick = { onSelect(key); state.dismiss() },
                        selected = key == value,
                        text = title,
                    )
                }
            }
        }
    }
}

internal class LxSelectableRowScope internal constructor(
    private val state: LxRangeSelectionState,
) {
    fun Modifier.dragSelectableRow(index: Int): Modifier = onGloballyPositioned {
        state.rowBounds[index] = it.boundsInParent()
    }
}

internal class LxRangeSelectionState {
    val rowBounds = mutableMapOf<Int, androidx.compose.ui.geometry.Rect>()

    fun prepare(rowCount: Int) {
        rowBounds.keys.removeAll { it >= rowCount }
    }

    fun rowContaining(position: Offset, rowCount: Int): Int? {
        return rowBounds.entries.firstOrNull { (index, bounds) ->
            index < rowCount && position.y >= bounds.top && position.y <= bounds.bottom
        }?.key
    }

    fun nearestRow(position: Offset, rowCount: Int): Int? {
        if (rowCount <= 0) return null
        return rowBounds.entries
            .filter { it.key < rowCount }
            .minByOrNull { (_, bounds) ->
                val center = (bounds.top + bounds.bottom) / 2f
                kotlin.math.abs(position.y - center)
            }?.key
    }
}

@Composable
internal fun LxSelectableList(
    ids: List<String>,
    selection: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable LxSelectableRowScope.() -> Unit,
) {
    val currentIds by rememberUpdatedState(ids)
    val currentSelection by rememberUpdatedState(selection)
    val currentChange by rememberUpdatedState(onSelectionChange)
    val state = remember { LxRangeSelectionState() }
    val scope = remember(state) { LxSelectableRowScope(state) }

    Column(
        modifier.pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                state.prepare(currentIds.size)
                val anchor = state.rowContaining(down.position, currentIds.size) ?: return@awaitEachGesture
                val baseSelection = currentSelection
                var appliedSelection = baseSelection
                var dragging = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (dragging) {
                            change.consume()
                            val end = state.nearestRow(change.position, currentIds.size) ?: anchor
                            val next = baseSelection + currentIds.rangeSelection(anchor, end)
                            if (next != appliedSelection) currentChange(next)
                        }
                        break
                    }
                    if (!dragging && (change.position - down.position).getDistance() >= viewConfiguration.touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        change.consume()
                        val end = state.nearestRow(change.position, currentIds.size) ?: anchor
                        val next = baseSelection + currentIds.rangeSelection(anchor, end)
                        if (next != appliedSelection) {
                            appliedSelection = next
                            currentChange(next)
                        }
                    }
                }
            }
        },
        content = { scope.content() },
    )
}

internal fun List<String>.rangeSelection(first: Int, second: Int): Set<String> {
    val start = minOf(first, second).coerceIn(indices)
    val end = maxOf(first, second).coerceIn(indices)
    return subList(start, end + 1).toSet()
}
@Composable
internal fun LxSelectionCount(count: Int, unit: String, modifier: Modifier = Modifier) {
    val active = count > 0
    val color = if (active) SaltTheme.colors.highlight else SaltTheme.colors.subText
    Box(
        modifier.heightIn(min = SaltTheme.dimens.item).clip(CircleShape)
            .background(color.copy(alpha = if (active) .15f else .09f))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("已选 $count $unit", color = color, style = SaltTheme.textStyles.sub, maxLines = 1)
    }
}

@Composable
internal fun LxButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    destructive: Boolean = false,
    glyph: LxGlyph? = null,
) {
    Button(
        onClick = onClick,
        text = text,
        modifier = modifier,
        enabled = enabled,
        appearance = if (primary) ButtonAppearance.Filled else ButtonAppearance.Subtle,
        intent = if (destructive) ButtonIntent.Destructive else ButtonIntent.Normal,
        size = ControlSize.Regular,
        leadingIcon = glyph?.let { { LxGlyphIcon(it, if (primary) SaltTheme.colors.onHighlight else SaltTheme.colors.text, Modifier.size(15.dp)) } },
    )
}

@Composable
internal fun LxNavigationRail(
    page: LxPage,
    select: (LxPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(188.dp).fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text("工作区", color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        LxPage.entries.forEach { item ->
            val selected = item == page
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .selectable(selected, onClick = { select(item) }, role = Role.Tab)
                    .background(if (selected) SaltTheme.colors.highlight.copy(alpha = .14f) else Color.Transparent)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LxGlyphIcon(pageGlyph(item), if (selected) SaltTheme.colors.highlight else SaltTheme.colors.subText,
                    Modifier.size(17.dp))
                Text(item.title, color = if (selected) SaltTheme.colors.highlight else SaltTheme.colors.text)
            }
        }
    }
}

private fun pageGlyph(page: LxPage): LxGlyph = when (page) {
    LxPage.SOURCE -> LxGlyph.Music
    LxPage.SEARCH -> LxGlyph.Search
    LxPage.PLAYLISTS -> LxGlyph.Playlist
    LxPage.DOWNLOADS -> LxGlyph.Download
    LxPage.LIBRARY -> LxGlyph.Library
}

@Composable
internal fun LxHeader(page: LxPage, busy: Boolean, close: () -> Unit, hostStatus: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(SaltTheme.colors.highlight.copy(alpha = .14f)), contentAlignment = Alignment.Center) {
                    LxGlyphIcon(LxGlyph.Music, SaltTheme.colors.highlight, Modifier.size(18.dp))
                }
                Text("LX 音源中心", style = SaltTheme.textStyles.largeTitle)
                if (busy) CircularProgressIndicator(Modifier.size(16.dp), color = SaltTheme.colors.highlight, strokeWidth = 2.dp)
            }
            Text(page.detail, color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub)
            Text(hostStatus, color = SaltTheme.colors.subText.copy(alpha = .78f), style = SaltTheme.textStyles.sub,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ProvideControlSize(ControlSize.Regular) {
            Button(onClick = close, text = "退出", appearance = ButtonAppearance.Subtle,
                leadingIcon = { LxGlyphIcon(LxGlyph.Exit, SaltTheme.colors.text, Modifier.size(15.dp)) })
        }
    }
}

@Composable
internal fun LxPageLayout(status: String, error: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        LxScroll(Modifier.weight(1f).fillMaxWidth(), content = content)
        Spacer(Modifier.height(8.dp))
        LxStatus(status, error)
    }
}

@Composable
internal fun LxActionRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
internal fun LxStatus(text: String, error: Boolean = false) {
    Text(
        text,
        color = if (error) SaltTheme.colors.error else SaltTheme.colors.subText,
        style = SaltTheme.textStyles.sub,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun LxEmptyState(title: String, detail: String, glyph: LxGlyph) {
    Column(
        Modifier.fillMaxWidth().height(140.dp).padding(horizontal = 24.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LxGlyphIcon(glyph, SaltTheme.colors.subText.copy(alpha = .45f), Modifier.size(34.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, color = SaltTheme.colors.text)
        Spacer(Modifier.height(5.dp))
        Text(detail, color = SaltTheme.colors.subText, style = SaltTheme.textStyles.sub)
    }
}

@Composable
internal fun LxSelectionMark(selected: Boolean) {
    Box(
        Modifier.size(22.dp).clip(CircleShape)
            .background(if (selected) SaltTheme.colors.highlight else SaltTheme.colors.subBackground),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) LxGlyphIcon(LxGlyph.Check, SaltTheme.colors.onHighlight, Modifier.size(14.dp))
    }
}

@Composable
internal fun LxProgress(progress: Double, indeterminate: Boolean, modifier: Modifier = Modifier) {
    if (indeterminate) {
        LinearProgressIndicator(
            modifier = modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
            color = SaltTheme.colors.highlight,
            backgroundColor = SaltTheme.colors.stroke.copy(alpha = .35f),
        )
    } else {
        LinearProgressIndicator(
            progress = progress.coerceIn(0.0, 1.0).toFloat(),
            modifier = modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
            color = SaltTheme.colors.highlight,
            backgroundColor = SaltTheme.colors.stroke.copy(alpha = .35f),
        )
    }
}
