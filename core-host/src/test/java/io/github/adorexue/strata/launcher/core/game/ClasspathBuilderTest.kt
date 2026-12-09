package io.github.adorexue.strata.launcher.core.game

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ClasspathBuilderTest {

    private lateinit var root: File
    private lateinit var gameDirectory: GameDirectory
    private lateinit var runtimeJars: List<File>

    @Before
    fun setUp() {
        root = Files.createTempDirectory("strata-cp").toFile()
        gameDirectory = GameDirectory(root)
        runtimeJars = listOf("lwjgl-opengl-3.3.1.jar", "lwjgl-3.3.1.jar")
            .map { name -> File(root, "runtime/$name").apply { parentFile.mkdirs(); writeText("stub") } }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `libraries first then client jar then runtime jars`() {
        val first = jar("libraries/org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar")
        val second = jar("libraries/com/mojang/brigadier/1.0.18/brigadier-1.0.18.jar")
        val client = jar("versions/1.20.1/1.20.1.jar")

        val entries = ClasspathBuilder.entries(gameDirectory, "1.20.1", runtimeJars)

        assertEquals(
            listOf(second.path, first.path, client.path, runtimeJars[1].path, runtimeJars[0].path),
            entries.map { it.absolutePath },
        )
    }

    @Test
    fun `classpath joins with the platform separator`() {
        jar("libraries/a/b/1.0/b-1.0.jar")
        jar("versions/1.20.1/1.20.1.jar")
        val classpath = ClasspathBuilder.classpath(gameDirectory, "1.20.1", runtimeJars, separator = ":")
        assertEquals(4, classpath.split(":").size)
        assertTrue(classpath.contains("b-1.0.jar"))
        assertTrue(classpath.contains("1.20.1.jar"))
    }

    @Test
    fun `missing files are dropped`() {
        val absent = File(root, "runtime/absent.jar")
        val entries = ClasspathBuilder.entries(gameDirectory, "1.20.1", listOf(absent))
        assertEquals(emptyList<String>(), entries.map { it.absolutePath })
    }

    @Test
    fun `duplicate library jars appear once`() {
        jar("libraries/org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar")
        val entries = ClasspathBuilder.entries(gameDirectory, "1.20.1")
        assertEquals(1, entries.size)
    }

    @Test
    fun `a missing manifest jar is covered by a runtime jar of the same name`() {
        val manifest = manifest(
            listOf("org.lwjgl:lwjgl-glfw:3.3.1", "com.mojang:brigadier:1.0.18"),
        )
        jar("libraries/com/mojang/brigadier/1.0.18/brigadier-1.0.18.jar")
        jar("versions/1.20.1/1.20.1.jar")
        val glfw = File(root, "runtime/lwjgl-glfw-3.3.1.jar").apply { parentFile.mkdirs(); writeText("stub") }

        val resolved = ClasspathBuilder.resolve(gameDirectory, "1.20.1", manifest, listOf(glfw))

        assertTrue(resolved.entries.any { it.name == "lwjgl-glfw-3.3.1.jar" })
        assertTrue(resolved.notes.any { it.startsWith("runtime substitute for missing org.lwjgl:lwjgl-glfw") })
        val glfwIndex = resolved.entries.indexOfFirst { it.name == "lwjgl-glfw-3.3.1.jar" }
        val clientIndex = resolved.entries.indexOfFirst { it.name == "1.20.1.jar" }
        assertTrue(glfwIndex < clientIndex)
    }

    @Test
    fun `unlisted runtime jars are appended last`() {
        jar("versions/1.20.1/1.20.1.jar")
        val packJar = File(root, "runtime/lwjgl-openal-3.3.1.jar").apply { parentFile.mkdirs(); writeText("stub") }

        val resolved = ClasspathBuilder.resolve(gameDirectory, "1.20.1", manifest(emptyList()), listOf(packJar))

        assertEquals(packJar.absolutePath, resolved.entries.last().absolutePath)
        assertTrue(resolved.notes.any { it == "runtime jar lwjgl-openal-3.3.1.jar" })
    }

    @Test
    fun `a jar nothing can supply is reported and skipped`() {
        val resolved = ClasspathBuilder.resolve(
            gameDirectory,
            "1.20.1",
            manifest(listOf("org.lwjgl:lwjgl-glfw:3.3.1")),
            emptyList(),
        )

        assertEquals(emptyList<String>(), resolved.entries.map { it.absolutePath })
        assertTrue(resolved.notes.any { it.startsWith("missing org.lwjgl:lwjgl-glfw") })
    }

    private fun manifest(libraries: List<String>) = VersionManifest(
        id = "1.20.1",
        mainClass = "net.minecraft.client.main.Main",
        assetIndexId = "5",
        libraries = libraries.map { name ->
            VersionManifest.LibraryEntry(
                name = name,
                path = VersionManifest.mavenPath(name),
                isNative = false,
            )
        },
        inheritsFrom = null,
        type = "release",
    )

    private fun jar(relativePath: String): File =
        File(root, relativePath).apply { parentFile.mkdirs(); writeText("stub") }
}
