package io.github.adorexue.strata.launcher.core.game

import io.github.adorexue.strata.launcher.core.model.GameLoader
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GameScannerTest {

    private lateinit var root: File
    private lateinit var gameDirectory: GameDirectory

    @Before
    fun setUp() {
        root = Files.createTempDirectory("strata-game").toFile()
        gameDirectory = GameDirectory(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `scans instances and skips empty directories`() {
        writeInstance("1.20.1", manifest = """{"id":"1.20.1","assetIndex":{"id":"5"}}""")
        writeInstance(
            "1.20.1-fabric",
            manifest = """{"id":"1.20.1-fabric","inheritsFrom":"1.20.1","mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient"}""",
            mods = listOf("sodium.jar", "lithium.jar"),
        )
        File(gameDirectory.versionsDir, "1.21-empty").mkdirs()

        val rows = GameScanner.scan(gameDirectory)

        assertEquals(listOf("1.20.1-fabric", "1.20.1"), rows.map { it.id })

        val fabric = rows.first()
        assertEquals("1.20.1", fabric.minecraftVersion)
        assertEquals(GameLoader.FABRIC, fabric.loader)
        assertEquals(2, fabric.modCount)
        assertTrue(fabric.isInstalled)

        val vanilla = rows.last()
        assertEquals(GameLoader.VANILLA, vanilla.loader)
        assertEquals(0, vanilla.modCount)
        assertEquals("1.20.1", vanilla.minecraftVersion)
    }

    @Test
    fun `instance without client jar is not installed`() {
        writeInstance("1.20.1", clientJar = false)
        val row = GameScanner.scan(gameDirectory).single()
        assertFalse(row.isInstalled)
    }

    @Test
    fun `version order is numeric and descending`() {
        writeInstance("1.20.9")
        writeInstance("1.20.10")
        writeInstance("1.9")
        val ids = gameDirectory.instanceIds()
        assertEquals(listOf("1.20.10", "1.20.9", "1.9"), ids)
    }

    @Test
    fun `loader is inferred from the instance id`() {
        assertEquals(GameLoader.VANILLA, GameScanner.detectLoader("1.20.1"))
        assertEquals(GameLoader.FABRIC, GameScanner.detectLoader("1.20.1-fabric"))
        assertEquals(GameLoader.FORGE, GameScanner.detectLoader("1.20.1-forge"))
        assertEquals(GameLoader.FORGE, GameScanner.detectLoader("1.20.1-NeoForge"))
    }

    @Test
    fun `missing version json still yields a row`() {
        writeInstance("1.20.1", manifest = null)
        val row = GameScanner.scan(gameDirectory).single()
        assertEquals("1.20.1", row.id)
        assertEquals("1.20.1", row.minecraftVersion)
        assertTrue(row.isInstalled)
    }

    private fun writeInstance(
        id: String,
        manifest: String? = """{"id":"$id"}""",
        clientJar: Boolean = true,
        mods: List<String> = emptyList(),
    ) {
        val dir = File(gameDirectory.versionsDir, id)
        dir.mkdirs()
        if (clientJar) File(dir, "$id.jar").writeText("stub")
        if (manifest != null) File(dir, "$id.json").writeText(manifest)
        if (mods.isNotEmpty()) {
            val modsDir = File(dir, "mods")
            modsDir.mkdirs()
            mods.forEach { name -> File(modsDir, name).writeText("stub") }
        }
    }
}
