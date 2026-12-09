package io.github.adorexue.strata.launcher.core.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionManifestTest {

    @Test
    fun `reads main class asset index and libraries`() {
        val manifest = VersionManifest.parse(SAMPLE_MANIFEST, "1.20.1")!!
        assertEquals("1.20.1", manifest.id)
        assertEquals("net.minecraft.client.main.Main", manifest.mainClass)
        assertEquals("5", manifest.assetIndexId)
        assertEquals(3, manifest.libraries.size)
        assertEquals(
            "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar",
            manifest.libraries[0].path,
        )
        assertEquals(
            "com/mojang/brigadier/1.0.18/brigadier-1.0.18.jar",
            manifest.libraries[1].path,
        )
        assertTrue(manifest.libraries[2].isNative)
        assertNull(manifest.inheritsFrom)
    }

    @Test
    fun `inheritsFrom marks a modded build`() {
        val manifest = VersionManifest.parse(
            """{"id":"1.20.1-fabric","inheritsFrom":"1.20.1","mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient","libraries":[]}""",
            "1.20.1-fabric",
        )!!
        assertEquals("1.20.1", manifest.inheritsFrom)
        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", manifest.mainClass)
        assertNull(manifest.assetIndexId)
    }

    @Test
    fun `falls back to the vanilla main class and the directory id`() {
        val manifest = VersionManifest.parse("""{"libraries":[]}""", "1.19.4")!!
        assertEquals("1.19.4", manifest.id)
        assertEquals(VersionManifest.DEFAULT_MAIN_CLASS, manifest.mainClass)
        assertFalse(manifest.libraries.isNotEmpty())
    }

    @Test
    fun `maven coordinates resolve to a libraries path`() {
        assertEquals(
            "org/lwjgl/lwjgl-opengl/3.3.1/lwjgl-opengl-3.3.1.jar",
            VersionManifest.mavenPath("org.lwjgl:lwjgl-opengl:3.3.1"),
        )
        assertEquals(
            "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1-natives-linux.jar",
            VersionManifest.mavenPath("org.lwjgl:lwjgl:3.3.1:natives-linux"),
        )
        assertNull(VersionManifest.mavenPath("broken"))
    }

    @Test
    fun `malformed json does not throw`() {
        assertNull(VersionManifest.parse("not json at all", "1.20.1"))
    }

    private companion object {
        val SAMPLE_MANIFEST = """
            {
              "id": "1.20.1",
              "type": "release",
              "mainClass": "net.minecraft.client.main.Main",
              "assetIndex": { "id": "5", "sha1": "abc" },
              "libraries": [
                {
                  "name": "org.lwjgl:lwjgl:3.3.1",
                  "downloads": { "artifact": { "path": "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar" } }
                },
                { "name": "com.mojang:brigadier:1.0.18" },
                {
                  "name": "org.lwjgl:lwjgl:3.3.1:natives-linux",
                  "natives": { "linux": "liblwjgl.so" }
                }
              ]
            }
        """.trimIndent()
    }
}
