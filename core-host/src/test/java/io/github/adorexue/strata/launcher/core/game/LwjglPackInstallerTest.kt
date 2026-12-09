package io.github.adorexue.strata.launcher.core.game

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LwjglPackInstallerTest {

    private lateinit var root: File
    private lateinit var archive: File
    private lateinit var destination: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("strata-lwjgl").toFile()
        archive = File(root, "strata-lwjgl-pack.zip")
        destination = File(root, "lwjgl")
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `a well formed pack extracts jars and natives`() {
        writePack(
            manifestFor(
                JAR_PATH to JAR,
                NATIVE_PATH to NATIVE,
            ),
        )

        val result = LwjglPackInstaller.install(archive, destination)

        assertTrue(result.toString(), result is LwjglInstallResult.Ready)
        val pack = (result as LwjglInstallResult.Ready).pack
        assertEquals(listOf("lwjgl-3.3.1.jar"), pack.jars.map { it.name })
        assertEquals(listOf("liblwjgl.so"), pack.natives.map { it.name })
        assertEquals("3.3.1", pack.version)
        assertTrue(File(destination, LwjglPackInstaller.MARKER).isFile)
    }

    @Test
    fun `a hash mismatch is refused`() {
        writePack(hashBrokenManifest(JAR.size, "0".repeat(64)))

        val result = LwjglPackInstaller.install(archive, destination)

        assertTrue(result.toString(), result is LwjglInstallResult.Failed)
        assertTrue((result as LwjglInstallResult.Failed).reason.startsWith("sha256 mismatch"))
    }

    @Test
    fun `a size mismatch is refused`() {
        writePack(hashBrokenManifest(JAR.size + 1, sha256(JAR)))

        val result = LwjglPackInstaller.install(archive, destination)

        assertTrue(result.toString(), result is LwjglInstallResult.Failed)
        assertTrue((result as LwjglInstallResult.Failed).reason.startsWith("size mismatch"))
    }

    @Test
    fun `entries escaping the destination are refused`() {
        ZipArchive.write(archive, mapOf("../evil.jar" to JAR))

        val result = LwjglPackInstaller.install(archive, destination)

        assertTrue(result.toString(), result is LwjglInstallResult.Failed)
        assertTrue((result as LwjglInstallResult.Failed).reason.contains("escapes the target directory"))
        assertFalse(File(root, "evil.jar").exists())
    }

    @Test
    fun `an empty archive is refused`() {
        ZipArchive.write(archive, emptyMap())

        val result = LwjglPackInstaller.install(archive, destination)

        assertTrue((result as LwjglInstallResult.Failed).reason == "archive is empty")
    }

    @Test
    fun `a pack without jars is refused`() {
        ZipArchive.write(archive, mapOf(NATIVE_PATH to NATIVE))

        val result = LwjglPackInstaller.install(archive, destination)

        assertTrue((result as LwjglInstallResult.Failed).reason == "archive has no LWJGL jars")
    }

    private fun writePack(manifest: String) {
        ZipArchive.write(
            archive,
            mapOf(
                "lwjgl-3.3.1/MANIFEST.json" to manifest.toByteArray(),
                JAR_PATH to JAR,
                NATIVE_PATH to NATIVE,
            ),
        )
    }

    private fun hashBrokenManifest(size: Int, sha: String): String =
        "{\"lwjglVersion\":\"3.3.1\",\"abi\":\"arm64-v8a\",\"files\":[" +
            "{\"path\":\"" + JAR_PATH + "\",\"size\":" + size + ",\"sha256\":\"" + sha + "\"}]}"

    private fun manifestFor(vararg files: Pair<String, ByteArray>): String {
        val entries = files.joinToString(",") { pair ->
            "{\"path\":\"" + pair.first + "\",\"size\":" + pair.second.size +
                ",\"sha256\":\"" + sha256(pair.second) + "\"}"
        }
        return "{\"lwjglVersion\":\"3.3.1\",\"abi\":\"arm64-v8a\",\"files\":[" + entries + "]}"
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val JAR_PATH = "lwjgl-3.3.1/libraries/org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar"
        const val NATIVE_PATH = "lwjgl-3.3.1/natives/linux/arm64/liblwjgl.so"
        val JAR = "jar".toByteArray()
        val NATIVE = "elf".toByteArray()
    }
}
