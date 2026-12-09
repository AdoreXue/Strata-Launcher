package io.github.adorexue.strata.launcher.core

import io.github.adorexue.strata.launcher.core.launch.MinecraftLaunchArguments
import io.github.adorexue.strata.launcher.core.model.AccountRef
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import io.github.adorexue.strata.launcher.core.model.RendererPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinecraftLaunchArgumentsTest {

    private fun config(account: AccountRef = AccountRef.Offline("Steve")) = LaunchConfig(
        versionId = "1.20.1",
        minecraftVersion = "1.20.1",
        javaMajorVersion = 17,
        memoryMegabytes = 4096,
        rendererPath = RendererPath.PATH_A,
        account = account,
    )

    private fun descriptor(nativeDir: String = "/data/app/base/lib/arm64") =
        MinecraftLaunchArguments.offlineClient(
            config = config(),
            gameDir = "/storage/emulated/0/Strata/.minecraft",
            assetsDir = "/storage/emulated/0/Strata/.minecraft/assets",
            assetIndex = "1.20",
            nativeLibraryDir = nativeDir,
        )

    private fun argAfter(argv: List<String>, key: String): String? {
        val index = argv.indexOf(key)
        return if (index >= 0 && index + 1 < argv.size) argv[index + 1] else null
    }

    @Test
    fun mainClassIsTheVanillaClient() {
        assertEquals("net.minecraft.client.main.Main", descriptor().mainClass)
    }

    @Test
    fun offlineSessionCarriesNameVersionAndDirectories() {
        val descriptor = descriptor()
        assertEquals("Steve", argAfter(descriptor.argv, "--username"))
        assertEquals("1.20.1", argAfter(descriptor.argv, "--version"))
        assertEquals(
            "/storage/emulated/0/Strata/.minecraft",
            argAfter(descriptor.argv, "--gameDir"),
        )
        assertEquals(
            "/storage/emulated/0/Strata/.minecraft/assets",
            argAfter(descriptor.argv, "--assetsDir"),
        )
        assertEquals("1.20", argAfter(descriptor.argv, "--assetIndex"))
        assertEquals("0", argAfter(descriptor.argv, "--accessToken"))
        assertEquals(descriptor.argc, descriptor.argv.size)
    }

    @Test
    fun libraryPropertiesFollowTheNativeLibraryDir() {
        val properties = descriptor().properties
        assertEquals("/data/app/base/lib/arm64", properties["java.library.path"])
        assertEquals("/data/app/base/lib/arm64", properties["org.lwjgl.librarypath"])
        assertEquals("libGL.so", properties["org.lwjgl.opengl.libname"])
        assertEquals(properties.size, descriptor().propCount)
    }

    @Test
    fun blankNativeLibraryDirSkipsLibraryProperties() {
        val properties = descriptor(nativeDir = "  ").properties
        assertTrue(properties.isEmpty())
    }

    @Test
    fun descriptorValidityRejectsBlankMainClassOrPropertyKey() {
        assertTrue(descriptor().isValid())
        assertFalse(descriptor().copy(mainClass = "  ").isValid())
        assertFalse(descriptor().copy(properties = mapOf(" " to "x")).isValid())
    }

    @Test
    fun microsoftProfileIdIsUsedAsUuid() {
        val account = AccountRef.Microsoft(displayName = "Alex", profileId = "abcd1234")
        val descriptor = MinecraftLaunchArguments.offlineClient(
            config = config(account),
            gameDir = "/game",
            assetsDir = "/game/assets",
            assetIndex = "1.20",
            nativeLibraryDir = "",
        )
        assertEquals("Alex", argAfter(descriptor.argv, "--username"))
        assertEquals("abcd1234", argAfter(descriptor.argv, "--uuid"))
    }
}
