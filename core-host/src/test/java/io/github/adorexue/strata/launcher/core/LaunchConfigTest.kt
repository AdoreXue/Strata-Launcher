package io.github.adorexue.strata.launcher.core

import io.github.adorexue.strata.launcher.core.model.AccountRef
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import io.github.adorexue.strata.launcher.core.model.RendererPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchConfigTest {

    private fun config(
        versionId: String = "1.21.4-fabric",
        javaMajor: Int = 17,
        memoryMb: Int = 2048,
        account: AccountRef = AccountRef.Offline("Player"),
    ) = LaunchConfig(
        versionId = versionId,
        minecraftVersion = "1.21.4",
        javaMajorVersion = javaMajor,
        memoryMegabytes = memoryMb,
        rendererPath = RendererPath.PATH_A,
        account = account,
    )

    @Test
    fun memoryIsClampedToSupportedRange() {
        assertEquals(LaunchConfig.MIN_MEMORY_MB, config(memoryMb = 64).normalized().memoryMegabytes)
        assertEquals(LaunchConfig.MAX_MEMORY_MB, config(memoryMb = 65_536).normalized().memoryMegabytes)
        assertEquals(4096, config(memoryMb = 4096).normalized().memoryMegabytes)
    }

    @Test
    fun unsupportedJavaVersionFallsBackToDefault() {
        assertEquals(LaunchConfig.DEFAULT_JAVA_MAJOR, config(javaMajor = 11).normalized().javaMajorVersion)
        assertEquals(21, config(javaMajor = 21).normalized().javaMajorVersion)
    }

    @Test
    fun blankVersionOrAccountIsInvalid() {
        assertFalse(config(versionId = "  ").isValid())
        assertFalse(config(account = AccountRef.Offline(" ")).isValid())
        assertTrue(config().isValid())
    }

    @Test
    fun rendererPathRoundTripsThroughId() {
        assertEquals(RendererPath.PATH_B, RendererPath.fromId("b"))
        assertEquals(RendererPath.PATH_A, RendererPath.fromId(null))
        assertEquals(RendererPath.PATH_A, RendererPath.fromId("unknown"))
    }
}
