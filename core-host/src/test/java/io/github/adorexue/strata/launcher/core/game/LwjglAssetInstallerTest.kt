package io.github.adorexue.strata.launcher.core.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

class LwjglAssetInstallerTest {

    private val destination = File(System.getProperty("java.io.tmpdir") ?: "/tmp", "lwjgl-test-${System.nanoTime()}").resolve("jars")

    private class FakeAssets(
        private val jars: Map<String, ByteArray>,
        private val manifest: String? = null,
    ) : LwjglAssetSource {
        var opened = 0
            private set

        override fun jarNames(): List<String> = jars.keys.sorted()

        override fun openJar(name: String): InputStream {
            opened++
            return ByteArrayInputStream(jars.getValue(name))
        }

        override fun manifestJson(): String? = manifest
    }

    @Test
    fun `copies every bundled jar once and remembers the listing`() {
        val assets = FakeAssets(mapOf("lwjgl-3.3.1.jar" to "a".toByteArray(), "lwjgl-opengl-3.3.1.jar" to "b".toByteArray()))

        val first = LwjglAssetInstaller.install(assets, destination)
        assertTrue(first is LwjglInstallResult.Ready)
        val pack = (first as LwjglInstallResult.Ready).pack
        assertEquals(listOf("lwjgl-3.3.1.jar", "lwjgl-opengl-3.3.1.jar"), pack.jars.map { it.name })
        assertEquals("a", pack.jars.first().readText())
        assertEquals(2, assets.opened)

        val second = LwjglAssetInstaller.install(assets, destination)
        assertTrue(second is LwjglInstallResult.Ready)
        assertEquals(2, assets.opened)
    }

    @Test
    fun `no jars in the apk is reported`() {
        val result = LwjglAssetInstaller.install(FakeAssets(emptyMap()), destination)

        assertTrue(result is LwjglInstallResult.Failed)
        assertTrue((result as LwjglInstallResult.Failed).reason.contains("no LWJGL jars"))
    }

    @Test
    fun `a manifest sha256 mismatch stops the copy`() {
        val jar = "payload".toByteArray()
        val manifest = """{"files":[{"path":"natives/lwjgl-3.3.1.jar","size":7,"sha256":"${"0".repeat(64)}"}]}"""
        val result = LwjglAssetInstaller.install(FakeAssets(mapOf("lwjgl-3.3.1.jar" to jar), manifest), destination)

        assertTrue(result is LwjglInstallResult.Failed)
        assertTrue((result as LwjglInstallResult.Failed).reason.contains("sha256 mismatch"))
        assertFalse(destination.resolve("lwjgl-3.3.1.jar").isFile)
    }

    @Test
    fun `a matching manifest is accepted`() {
        val jar = "payload".toByteArray()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(jar)
            .joinToString("") { "%02x".format(it) }
        val manifest = """{"files":[{"path":"natives/lwjgl-3.3.1.jar","size":${jar.size},"sha256":"$digest"}]}"""

        val result = LwjglAssetInstaller.install(FakeAssets(mapOf("lwjgl-3.3.1.jar" to jar), manifest), destination)

        assertTrue(result is LwjglInstallResult.Ready)
    }

    @Test
    fun `a deleted jar is copied again`() {
        val assets = FakeAssets(mapOf("lwjgl-3.3.1.jar" to "a".toByteArray()))
        LwjglAssetInstaller.install(assets, destination)
        destination.resolve("lwjgl-3.3.1.jar").delete()

        assertTrue(LwjglAssetInstaller.install(assets, destination) is LwjglInstallResult.Ready)
        assertTrue(destination.resolve("lwjgl-3.3.1.jar").isFile)
    }
}
