@file:OptIn(
    com.xuncorp.spw.workshop.api.UnstableSpwWorkshopApi::class,
    androidx.compose.runtime.InternalComposeApi::class,
)
package com.lxs4spw.lx.ui.host

import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lxs4spw.lx.core.Log
import com.lxs4spw.lx.host.HostCompatibility
import com.moriafly.salt.ui.SaltTheme
import com.xuncorp.spw.workshop.api.PluginPermission
import com.xuncorp.spw.workshop.api.WorkshopApi
import com.xuncorp.spw.workshop.api.hook.MethodHook
import com.xuncorp.spw.workshop.api.hook.MethodHookParam
import io.github.gaboron.spwhooks.Members
import io.github.gaboron.spwhooks.navigation.HostBytecodeIndex
import io.github.gaboron.spwhooks.navigation.HostUiDiscovery
import java.awt.EventQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object LxHostUi {
    private var integration: HostUiIntegration? = null

    @JvmStatic
    fun start() {
        if (integration != null) return
        integration = HostUiIntegration().also { it.start() }
    }

    @JvmStatic
    fun stop() {
        integration?.close()
        integration = null
    }

    @JvmStatic
    fun open() {
        Log.i("host-ui", "配置页请求打开 LX 音源中心")
        val active = integration
        if (active == null) {
            toast("LX 音源中心尚未启动，请重新启用模组", WorkshopApi.Ui.ToastType.Warning)
            return
        }
        active.open()
    }

    @JvmStatic
    fun available(): Boolean = integration?.available() == true

    @JvmStatic
    fun statusText(): String = integration?.statusText() ?: "尚未启动"
}

internal class LxWorkspace {
    val session = LxWorkspaceSession()
    var available: Boolean = false
    var inlineComposed: Boolean = false
    var pendingOpen: Boolean = false
    var beforeOpen: () -> Unit = {}
    var mode: WorkspaceHostMode = WorkspaceHostMode.OVERLAY

    fun open() {
        Log.i("host-ui", "打开 LX 音源中心：available=$available")
        if (!available) {
            pendingOpen = true
            toast("LX 音源中心正在准备宿主界面", WorkshopApi.Ui.ToastType.Warning)
            return
        }
        if (mode == WorkspaceHostMode.INLINE) runCatching(beforeOpen).onFailure { Log.w("host-ui", "打开 LX 音源中心失败：$it", it) }
        session.refreshAll()
        session.state.page = LxPage.SOURCE
        session.state.active = true
        Log.i("host-ui", "LX 音源中心状态已切换为打开")
        toast("正在打开 LX 音源中心", WorkshopApi.Ui.ToastType.Success)
    }

    fun requestClose(action: () -> Unit): Boolean {
        if (!session.state.active) return false
        session.state.active = false
        runCatching(action).onFailure { Log.w("host-ui", "恢复宿主导航失败：$it", it) }
        return true
    }

    fun close() {
        session.state.active = false
        session.close()
    }
}

internal class HostUiIntegration : AutoCloseable {
    private val workspace = LxWorkspace()
    private val worker = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "spw-lx-host-ui").apply { isDaemon = true }
    }
    private val permissionPending = AtomicBoolean()
    private var hooks: LxHostHooks? = null
    @Volatile private var stopped = false
    @Volatile private var status = "正在识别宿主导航"

    fun start() {
        worker.execute(::discover)
        worker.scheduleWithFixedDelay({
            if (!stopped && !hasPermission() && permissionPending.compareAndSet(false, true)) {
                EventQueue.invokeLater {
                    permissionPending.set(false)
                    if (!stopped && !hasPermission()) release("未授予修改应用行为与界面权限")
                }
            }
        }, 1, 1, TimeUnit.SECONDS)
    }

    fun open() {
        if (workspace.available) workspace.open()
        else {
            workspace.pendingOpen = true
            toast("LX 音源中心正在准备，宿主导航接入完成后会自动打开", WorkshopApi.Ui.ToastType.Warning)
        }
    }

    fun available(): Boolean = workspace.available
    fun statusText(): String = status

    private fun discover() {
        if (stopped) return
        if (!hasPermission()) {
            EventQueue.invokeLater { if (!stopped) release("缺少宿主界面修改权限") }
            return
        }
        try {
            val host = WorkshopApi.instance.javaClass
            val index = HostBytecodeIndex.read(host)
            val targets = HostUiEntry.discover(index)
            EventQueue.invokeLater {
                if (!stopped) install(targets, host.classLoader)
            }
        } catch (error: Throwable) {
            // 插件停用会中断字节码扫描，Helper 也可能抛出 IOException 或 CancellationException。
            if (stopped || Thread.currentThread().isInterrupted || error is InterruptedException) return
            Log.w("host-ui", "宿主界面发现失败：$error", error)
            EventQueue.invokeLater { if (!stopped) release("宿主界面发现失败：${brief(error)}") }
        }
    }

    private fun install(entry: HostUiEntry, loader: ClassLoader) {
        val lyricsConflict = HostCompatibility.spwLyricsUiConflict()
        var overlayReason = if (lyricsConflict) "SPW-Lyrics 已启动或待启动" else "未找到完整导航入口"
        val bridge = if (lyricsConflict) null else entry.inlineTargets?.let {
            runCatching { LxHostBridge(it, loader, workspace) }.onFailure { error ->
                overlayReason = "内嵌页面绑定失败（${error.javaClass.simpleName}）"
                Log.w("host-ui", "内嵌页面绑定失败，切换主窗口覆盖层：${brief(error)}")
            }.getOrNull()
        }
        val activeHooks = LxHostHooks(bridge, workspace)
        try {
            activeHooks.installEntry(entry, loader)
        } catch (error: Throwable) {
            activeHooks.close()
            workspace.available = false
            status = "宿主入口接入失败：${brief(error)}"
            Log.w("host-ui", status, error)
            toast(status, WorkshopApi.Ui.ToastType.Error)
            HostCompatibility.set(
                "ui-entry", "LX 顶部入口", HostCompatibility.CapabilityStatus.UNAVAILABLE, status,
            )
            return
        }

        var mode = if (bridge == null) {
            WorkspaceHostMode.OVERLAY
        } else {
            WorkspaceHostMode.INLINE
        }
        if (mode == WorkspaceHostMode.INLINE) {
            try {
                activeHooks.installInline()
            } catch (error: Throwable) {
                activeHooks.closeInline()
                mode = WorkspaceHostMode.OVERLAY
                overlayReason = "内嵌 Hook 安装失败（${error.javaClass.simpleName}）"
                Log.w("host-ui", "宿主内嵌页面不可用，切换主窗口覆盖层：${brief(error)}", error)
            }
        }

        hooks = activeHooks
        workspace.mode = mode
        workspace.beforeOpen = if (mode == WorkspaceHostMode.INLINE && bridge != null) bridge::enter else ({})
        workspace.available = true
        status = "宿主入口已就绪；工作区${mode.label}"
        HostCompatibility.set(
            "ui-entry", "LX 顶部入口", HostCompatibility.CapabilityStatus.AVAILABLE, "顶部按钮已注入",
        )
        HostCompatibility.set(
            "ui-workspace", "LX 工作区",
            if (mode == WorkspaceHostMode.INLINE) HostCompatibility.CapabilityStatus.AVAILABLE
            else HostCompatibility.CapabilityStatus.DEGRADED,
            if (mode == WorkspaceHostMode.INLINE) "宿主内嵌页面"
            else "$overlayReason，使用主窗口覆盖层",
        )
        Log.i("host-ui", "LX 音源中心已接入宿主主窗口，工作区模式=${mode.label}")
        if (workspace.pendingOpen) {
            workspace.pendingOpen = false
            workspace.open()
        }
    }

    private fun release(reason: String) {
        status = reason
        workspace.available = false
        workspace.inlineComposed = false
        val active = hooks
        hooks = null
        runCatching { active?.close() }.onFailure { Log.w("host-ui", "清理宿主界面 Hook 失败：$it", it) }
        workspace.session.state.active = false
        HostCompatibility.set("ui-entry", "LX 顶部入口", HostCompatibility.CapabilityStatus.UNAVAILABLE, reason)
        HostCompatibility.set("ui-workspace", "LX 工作区", HostCompatibility.CapabilityStatus.UNAVAILABLE, reason)
    }

    override fun close() {
        stopped = true
        worker.shutdownNow()
        if (EventQueue.isDispatchThread()) release("插件已停止")
        else EventQueue.invokeLater { release("插件已停止") }
        workspace.close()
    }

    private fun hasPermission(): Boolean = runCatching {
        WorkshopApi.manager.isPermissionGranted(PluginPermission.CLASS_TRANSFORM)
    }.getOrDefault(false)
}

internal class LxHostBridge(
    val targets: HostUiDiscovery.Targets,
    private val loader: ClassLoader,
    private val workspace: LxWorkspace,
) {
    private val pageMethod = method(targets.page().target())
    private val navigate = method(targets.navigate())
    private val collapsePlayer = method(targets.collapsePlayer())
    private val playerState = field(targets.playerState())
    private val playerExpandedMethod = method(targets.playerExpanded())
    private val hostBack = method(targets.back())
    private val backStack = field(targets.backStack())
    private val locals = targets.locals().map(::field)
    var replaying: Boolean = false
        private set
    private var navigator: Any? = null

    fun method(key: HostBytecodeIndex.Method): java.lang.reflect.Method =
        Members.method(loader, key.owner(), key.name(), key.descriptor())

    private fun field(key: HostBytecodeIndex.Field): java.lang.reflect.Field =
        Members.field(loader, key.owner(), key.name(), key.descriptor())

    fun capture(composer: androidx.compose.runtime.Composer) {
        Log.d("host-ui", "捕获宿主导航上下文：locals=${locals.size}")
        try {
            for (field in locals) {
                @Suppress("UNCHECKED_CAST")
                val local = field.get(null) as androidx.compose.runtime.CompositionLocal<Any?>
                val value = composer.consume(local)
                if (backStack.declaringClass.isInstance(value)) {
                    navigator = value
                    Log.i("host-ui", "宿主导航上下文已捕获：${value!!.javaClass.name}")
                    return
                }
            }
            Log.w("host-ui", "未找到宿主导航上下文")
        } catch (error: Throwable) {
            Log.w("host-ui", "捕获宿主导航上下文失败：$error", error)
        }
    }
    fun ready(): Boolean = navigator != null

    fun playerExpanded(): Boolean = navigator?.let { playerExpandedMethod.invoke(playerState.get(it)) as Boolean } == true

    fun back() {
        if (playerExpanded()) {
            replaying = true
            try { hostBack.invoke(navigator) } finally { replaying = false }
        } else workspace.requestClose {}
    }

    fun enter() {
        val host = navigator ?: run { Log.w("host-ui", "打开页面失败：导航上下文为空"); return }
        val current = (backStack.get(host) as? List<*>)?.lastOrNull() ?: return
        replaying = true
        try {
            runCatching { collapsePlayer.invoke(host) }
            navigate.invoke(host, current)
        } catch (error: Throwable) {
            Log.d("host-ui", "宿主播放器收起失败：$error")
        } finally {
            replaying = false
        }
    }

    @Composable
    fun HostPage() {
        pageMethod.invoke(null, currentComposer, 0)
    }
}

internal class LxHostHooks(
    private val bridge: LxHostBridge?,
    private val workspace: LxWorkspace,
) : AutoCloseable {
    private val entryHandles = mutableListOf<AutoCloseable>()
    private val inlineHandles = mutableListOf<AutoCloseable>()

    @Composable
    private fun Entry(caption: java.lang.reflect.Method) {
        if (bridge != null && workspace.mode == WorkspaceHostMode.INLINE && !bridge.ready()) bridge.capture(currentComposer)
        val active = workspace.session.state.active
        if (active && !workspace.inlineComposed) HostLxDialog(bridge, workspace)
        val icon: @Composable BoxScope.() -> Unit = {
            LxGlyphIcon(LxGlyph.Music, SaltTheme.colors.text, Modifier.align(Alignment.Center).size(20.dp))
        }
        caption.invoke(null, { Log.i("host-ui", "顶部 LX 音源入口被点击"); workspace.open() }, "LX 音源", Modifier, true, null, 0f, icon, currentComposer, 0, 32)
    }

    fun installEntry(target: HostUiEntry, loader: ClassLoader) {
        val entry = target.site
        val key = target.control
        val caption = Members.method(loader, key.owner(), key.name(), key.descriptor())
        entryHandles += WorkshopApi.hookRegistrar.afterComposable(
            entry.target().owner().replace('/', '.'),
            entry.target().name(),
            entry.caller().replace('/', '.'),
            parameterTypes = emptyList(),
        ) { Entry(caption) }
        Log.i("host-ui", "顶部入口注入 Hook 已注册：${entry.target().owner()}#${entry.target().name()}")
    }

    fun installInline() {
        val bridge = checkNotNull(bridge)
        try {
            val targets = bridge.targets
            for (key in targets.navigation() + targets.back() + targets.closeWindow()) {
                val reflected = bridge.method(key)
                inlineHandles += WorkshopApi.hookRegistrar.hookMethod(
                    key.owner().replace('/', '.'),
                    key.name(),
                    reflected.parameterTypes.map { it.name },
                    object : MethodHook(80) {
                        override fun before(call: MethodHookParam) {
                            if (bridge.replaying || !workspace.session.state.active) return
                            val receiver = call.thisObject
                            val args = call.args.copyOf()
                            call.setResult(if (key == targets.closeWindow()) Unit else null)
                            workspace.requestClose {
                                if (key != targets.back()) reflected.invoke(receiver, *args)
                            }
                        }
                    },
                )
            }
            val page = targets.page()
            inlineHandles += WorkshopApi.hookRegistrar.replaceComposable(
                page.target().owner().replace('/', '.'),
                page.target().name(),
                page.caller().replace('/', '.'),
                parameterTypes = emptyList(),
                priority = 80,
            ) { HostLxSurface(bridge, workspace) }
            Log.i("host-ui", "宿主页面替换 Hook 已注册：${page.target().owner()}#${page.target().name()}")
        } catch (failure: Throwable) {
            closeInline()
            throw failure
        }
    }

    fun closeInline() {
        closeHandles(inlineHandles)
    }

    override fun close() {
        closeInline()
        closeHandles(entryHandles)
    }

    private fun closeHandles(handles: MutableList<AutoCloseable>) {
        var failure: Throwable? = null
        handles.asReversed().toList().forEach { handle ->
            runCatching { handle.close() }.onSuccess { handles.remove(handle) }.onFailure {
                if (failure == null) failure = it else failure.addSuppressed(it)
            }
        }
        failure?.let { throw it }
    }
}

@Composable
private fun HostLxSurface(bridge: LxHostBridge, workspace: LxWorkspace) {
    workspace.inlineComposed = true
    DisposableEffect(Unit) {
        onDispose { workspace.inlineComposed = false }
    }
    val active = workspace.session.state.active
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .drawWithContent { if (!active) drawContent() }
                .focusProperties { canFocus = !active }
                .pointerInput(active) {
                    if (active) awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
                .then(if (active) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
            bridge.HostPage()
            if (!bridge.ready()) bridge.capture(currentComposer)
        }
        if (active) HostLxWorkspaceOverlay(workspace) { bridge.back() }
    }
}

@Composable
private fun HostLxDialog(bridge: LxHostBridge?, workspace: LxWorkspace) {
    LaunchedEffect(Unit) {
        Log.i("host-ui", "宿主页面替换不可用，音源中心使用全屏 Compose 回退")
    }
    val dismiss: () -> Unit = {
        if (workspace.mode == WorkspaceHostMode.INLINE && bridge != null) bridge.back() else workspace.requestClose {}
    }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        Box(Modifier.fillMaxSize()) {
            HostLxWorkspaceOverlay(workspace, dismiss)
        }
    }
}

@Composable
private fun HostLxWorkspaceOverlay(workspace: LxWorkspace, close: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    WorkspaceInputSurface(
        Modifier.fillMaxSize().padding(bottom = 96.dp).focusRequester(focus)
            .onKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                    close(); true
                } else false
            }.focusGroup().focusable(),
    ) {
        val scrollbar = LocalScrollbarStyle.current.copy(
            unhoverColor = SaltTheme.colors.subText.copy(alpha = .30f),
            hoverColor = SaltTheme.colors.subText.copy(alpha = .70f),
            hoverDurationMillis = 160,
        )
        CompositionLocalProvider(LocalScrollbarStyle provides scrollbar) {
            Box(Modifier.fillMaxSize().background(SaltTheme.colors.background.copy(alpha = .985f))) {
                LxWorkspaceContent(workspace.session, close)
            }
        }
    }
}

@Composable
private fun WorkspaceInputSurface(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier) {
        Box(Modifier.matchParentSize().pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
        })
        content()
    }
}

private fun toast(message: String, type: WorkshopApi.Ui.ToastType) {
    runCatching { WorkshopApi.ui.toast(message, type) }
}
