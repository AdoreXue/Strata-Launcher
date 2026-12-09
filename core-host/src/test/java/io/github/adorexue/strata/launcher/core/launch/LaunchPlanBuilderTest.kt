package io.github.adorexue.strata.launcher.core.launch

import io.github.adorexue.strata.launcher.core.game.GameDirectory
import io.github.adorexue.strata.launcher.core.model.AccountRef
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import io.github.adorexue.strata.launcher.core.model.RendererPath
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LaunchPlanBuilderTest {

    private lateinit var root: File
    private lateinit var gameDirectory: GameDirectory

    @Before
    fun setUp() {
        root = Files.createTempDirectory("strata-plan").toFile()
        gameDirectory = GameDirectory(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `builds a plan for a complete instance`() {
        writeInstance("1.20.1", """{"id":"1.20.1","assetIndex":{"id":"5"},"mainClass":"net.minecraft.client.main.Main"}""")
        jar("libraries/org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar")

        val result = LaunchPlanBuilder.build(config("1.20.1"), gameDirectory, "/data/app/lib")

        assertTrue(result is LaunchPlanBuilder.Result.Ready)
        val plan = (result as LaunchPlanBuilder.Result.Ready).plan
        assertEquals("1.20.1", plan.instanceId)
        assertEquals("5", plan.assetIndexId)
        assertEquals(2, plan.classPathEntryCount)
        assertEquals("net.minecraft.client.main.Main", plan.descriptor.mainClass)
        assertEquals("/data/app/lib", plan.descriptor.properties["java.library.path"])
        assertTrue(plan.descriptor.argv.contains("--assetIndex"))
        assertTrue(plan.descriptor.argv.contains("5"))
    }

    @Test
    fun `manifest main class wins for a modded instance`() {
        writeInstance(
            "1.20.1-fabric",
            """{"id":"1.20.1-fabric","inheritsFrom":"1.20.1","assetIndex":{"id":"5"},"mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient"}""",
        )
        val result = LaunchPlanBuilder.build(config("1.20.1-fabric"), gameDirectory, "")
        val plan = (result as LaunchPlanBuilder.Result.Ready).plan
        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", plan.descriptor.mainClass)
        assertTrue(plan.descriptor.properties.isEmpty())
    }

    @Test
    fun `missing client jar is reported`() {
        File(gameDirectory.versionsDir, "1.20.1").mkdirs()
        File(gameDirectory.versionsDir, "1.20.1/1.20.1.json")
            .writeText("""{"id":"1.20.1","assetIndex":{"id":"5"}}""")

        val result = LaunchPlanBuilder.build(config("1.20.1"), gameDirectory, "")
        assertTrue(result is LaunchPlanBuilder.Result.Unavailable)
    }

    @Test
    fun `missing asset index is reported`() {
        writeInstance("1.20.1", """{"id":"1.20.1"}""")
        val result = LaunchPlanBuilder.build(config("1.20.1"), gameDirectory, "")
        assertTrue(result is LaunchPlanBuilder.Result.Unavailable)
        assertTrue((result as LaunchPlanBuilder.Result.Unavailable).reason.contains("asset index"))
    }

    @Test
    fun `incomplete config is rejected`() {
        val result = LaunchPlanBuilder.build(config(""), gameDirectory, "")
        assertTrue(result is LaunchPlanBuilder.Result.Unavailable)
    }

    private fun config(instanceId: String) = LaunchConfig(
        versionId = instanceId,
        minecraftVersion = "1.20.1",
        javaMajorVersion = 17,
        memoryMegabytes = 2048,
        rendererPath = RendererPath.PATH_A,
        account = AccountRef.Offline("Player"),
    )

    private fun writeInstance(id: String, manifest: String) {
        val dir = File(gameDirectory.versionsDir, id)
        dir.mkdirs()
        File(dir, "$id.json").writeText(manifest)
        File(dir, "$id.jar").writeText("stub")
    }

    private fun jar(relativePath: String): File =
        File(root, relativePath).apply { parentFile.mkdirs(); writeText("stub") }
}
