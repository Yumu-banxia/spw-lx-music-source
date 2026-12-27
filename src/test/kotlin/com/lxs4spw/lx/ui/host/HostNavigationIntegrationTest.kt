package com.lxs4spw.lx.ui.host

import io.github.gaboron.spwhooks.navigation.HostBytecodeIndex
import io.github.gaboron.spwhooks.navigation.HostUiDiscovery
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
        assumeTrue(Files.isRegularFile(archive), "SPW host archive is unavailable")

        val targets = HostUiDiscovery.discover(HostBytecodeIndex.read(archive))
        assertNotNull(targets.page())
        assertNotNull(targets.captionEntry())
        assertNotNull(targets.captionControl())
        assertTrue(targets.navigation().isNotEmpty())
    }
}
