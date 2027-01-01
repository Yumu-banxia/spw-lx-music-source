package com.lxs4spw.lx.ui.host

import io.github.gaboron.spwhooks.navigation.HostBytecodeIndex
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class HostNavigationIntegrationTest {
    @Test
    fun discoversCurrentSpwNavigationTargets() {
        assumeTrue("1" == System.getenv("SPW_LX_LIVE"), "set SPW_LX_LIVE=1 to run")
        val archive = Path.of(
            System.getenv("SPW_LX_HOST_ARCHIVE")
                ?: "F:\\Software\\Steam\\steamapps\\common\\Salt Player for Windows\\app\\ffmpeg-x64.dll",
        )
        assumeTrue(Files.isRegularFile(archive) || Files.isDirectory(archive), "SPW host archive is unavailable")

        val entry = HostUiEntry.discover(HostBytecodeIndex.read(archive))
        assertNotNull(entry.site)
        assertNotNull(entry.control)
        if (System.getenv("SPW_LX_EXPECT_OVERLAY") == "1") {
            assertNull(entry.inlineTargets)
            return
        }
        val targets = requireNotNull(entry.inlineTargets) { "Expected full host navigation" }
        assertNotNull(targets.page())
        assertNotNull(targets.captionEntry())
        assertNotNull(targets.captionControl())
        assertTrue(targets.navigation().isNotEmpty())
    }
}
