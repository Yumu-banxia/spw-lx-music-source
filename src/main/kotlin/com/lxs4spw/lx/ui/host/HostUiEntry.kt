package com.lxs4spw.lx.ui.host

import io.github.gaboron.spwhooks.navigation.HostBytecodeIndex
import io.github.gaboron.spwhooks.navigation.HostUiDiscovery
import java.lang.reflect.Modifier

/** 顶部入口可独立承载覆盖层。页面或导航目标不完整时不安装任何内嵌 Hook。 */
internal class HostUiEntry(
    val site: HostUiDiscovery.Site,
    val control: HostBytecodeIndex.Method,
    val inlineTargets: HostUiDiscovery.Targets?,
) {
    companion object {
        private const val COMPOSABLE = "(Landroidx/compose/runtime/Composer;I)V"
        private const val CAPTION = "(Lkotlin/jvm/functions/Function0;Ljava/lang/String;" +
            "Landroidx/compose/ui/Modifier;ZLjava/lang/String;FLkotlin/jvm/functions/Function3;" +
            "Landroidx/compose/runtime/Composer;II)V"

        fun discover(index: HostBytecodeIndex): HostUiEntry {
            val targets = try {
                HostUiDiscovery.discover(index)
            } catch (failure: IllegalStateException) {
                return captionOnly(index) ?: throw failure
            }
            return HostUiEntry(targets.captionEntry(), targets.captionControl(), targets)
        }

        private fun captionOnly(index: HostBytecodeIndex): HostUiEntry? {
            val bodies = index.methods()
            val control = bodies.singleOrNull {
                Modifier.isStatic(it.flags()) && it.method().descriptor() == CAPTION
            }?.method() ?: return null
            val entry = bodies.singleOrNull {
                it.method().descriptor() == COMPOSABLE && control in it.calls()
            }?.method() ?: return null
            // 忽略 Compose 在同类中生成的重启回调，外部调用必须唯一。
            val caller = bodies.singleOrNull {
                it.method().owner() != entry.owner() && entry in it.calls()
            } ?: return null
            if (!caller.method().descriptor().contains("Landroidx/compose/runtime/Composer;") ||
                caller.calls().count { it == entry } != 1
            ) return null
            return HostUiEntry(HostUiDiscovery.Site(entry, caller.method().owner()), control, null)
        }
    }
}
