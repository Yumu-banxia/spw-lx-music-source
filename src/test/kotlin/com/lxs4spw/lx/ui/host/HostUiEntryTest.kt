package com.lxs4spw.lx.ui.host

import io.github.gaboron.spwhooks.navigation.HostBytecodeIndex
import io.github.gaboron.spwhooks.navigation.HostBytecodeIndex.Body
import io.github.gaboron.spwhooks.navigation.HostBytecodeIndex.Method
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier

class HostUiEntryTest {
    private val compose = "(Landroidx/compose/runtime/Composer;I)V"
    private val control = Method(
        "host/Control", "a", "(Lkotlin/jvm/functions/Function0;Ljava/lang/String;" +
            "Landroidx/compose/ui/Modifier;ZLjava/lang/String;FLkotlin/jvm/functions/Function3;" +
            "Landroidx/compose/runtime/Composer;II)V",
    )
    private val entry = Method("host/Entry", "b", compose)
    private val caller = Method("host/Window", "c", compose)

    private fun index(vararg callers: Body) = HostBytecodeIndex(
        listOf(
            Body(control, Modifier.STATIC, emptyList(), emptyList()),
            Body(entry, Modifier.STATIC, listOf(control), emptyList()),
            Body(Method("host/Entry", "restart", compose), Modifier.STATIC, listOf(entry), emptyList()),
        ) + callers,
        emptyList(),
    )

    @Test
    fun keepsUniqueCaptionWhenNavigationIsMissing() {
        val targets = HostUiEntry.discover(index(Body(caller, Modifier.STATIC, listOf(entry), emptyList())))
        assertEquals(entry, targets.site.target())
        assertEquals(caller.owner(), targets.site.caller())
        assertEquals(control, targets.control)
        assertNull(targets.inlineTargets)
    }

    @Test
    fun rejectsMissingAndAmbiguousExternalCallSites() {
        assertThrows(IllegalStateException::class.java) { HostUiEntry.discover(index()) }
        assertThrows(IllegalStateException::class.java) {
            HostUiEntry.discover(index(Body(caller, Modifier.STATIC, listOf(entry, entry), emptyList())))
        }
        assertThrows(IllegalStateException::class.java) {
            HostUiEntry.discover(index(
                Body(caller, Modifier.STATIC, listOf(entry), emptyList()),
                Body(Method("host/Other", "d", compose), Modifier.STATIC, listOf(entry), emptyList()),
            ))
        }
    }
}
