package io.github.adorexue.strata.launcher.core.versions

import io.github.adorexue.strata.launcher.core.game.GameDirectory
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FileVersionRepositoryTest {

    private lateinit var root: File
    private lateinit var gameDirectory: GameDirectory

    @Before
    fun setUp() {
        root = Files.createTempDirectory("strata-repo").toFile()
        gameDirectory = GameDirectory(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `starts empty and publishes scanned instances on refresh`() = runBlocking {
        createInstance("1.20.1")
        val repository = FileVersionRepository(gameDirectory, Dispatchers.Unconfined)

        assertTrue(repository.versions.value.isEmpty())

        repository.refresh()

        assertEquals(listOf("1.20.1"), repository.versions.value.map { it.id })
    }

    @Test
    fun `refresh picks up instances added later`() = runBlocking {
        val repository = FileVersionRepository(gameDirectory, Dispatchers.Unconfined)
        repository.refresh()
        assertTrue(repository.versions.value.isEmpty())

        createInstance("1.21.1")
        repository.refresh()

        assertEquals(listOf("1.21.1"), repository.versions.value.map { it.id })
    }

    @Test
    fun `missing game directory scans to an empty list`() = runBlocking {
        val repository = FileVersionRepository(GameDirectory(File(root, "absent")), Dispatchers.Unconfined)
        repository.refresh()
        assertTrue(repository.versions.value.isEmpty())
    }

    private fun createInstance(id: String) {
        val dir = File(gameDirectory.versionsDir, id)
        dir.mkdirs()
        File(dir, "$id.json").writeText("""{"id":"$id","assetIndex":{"id":"5"}}""")
        File(dir, "$id.jar").writeText("stub")
    }
}
