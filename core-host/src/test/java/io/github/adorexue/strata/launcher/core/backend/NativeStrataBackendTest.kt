package io.github.adorexue.strata.launcher.core.backend

import io.github.adorexue.strata.launcher.core.game.GameDirectory
import io.github.adorexue.strata.launcher.core.jni.NativeJvmConfig
import io.github.adorexue.strata.launcher.core.jni.NativeLaunchDescriptor
import io.github.adorexue.strata.launcher.core.jni.NativeRuntimeConfig
import io.github.adorexue.strata.launcher.core.jni.RunMainResult
import io.github.adorexue.strata.launcher.core.jni.StrataJvmApi
import io.github.adorexue.strata.launcher.core.jni.StrataStatus
import io.github.adorexue.strata.launcher.core.jre.JreFetcher
import io.github.adorexue.strata.launcher.core.jre.JreInstaller
import io.github.adorexue.strata.launcher.core.jre.JreSource
import io.github.adorexue.strata.launcher.core.jre.TarArchive
import io.github.adorexue.strata.launcher.core.model.AccountRef
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import io.github.adorexue.strata.launcher.core.model.LaunchStage
import io.github.adorexue.strata.launcher.core.model.RendererPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NativeStrataBackendTest {

    private val gameRoot = Files.createTempDirectory("game").toFile()
    private val filesDir = Files.createTempDirectory("files").toFile()
    private val cacheDir = Files.createTempDirectory("cache").toFile()

    private class FakeApi(private val exitCode: Int = 0) : StrataJvmApi {
        val calls = mutableListOf<String>()

        override fun runtimeInit(config: NativeRuntimeConfig): Int {
            calls += "runtimeInit"
            return StrataStatus.OK
        }

        override fun runtimeShutdown(): Int {
            calls += "runtimeShutdown"
            return StrataStatus.OK
        }

        override fun jvmBoot(config: NativeJvmConfig): Int {
            calls += "jvmBoot:" + config.classPath
            return StrataStatus.OK
        }

        override fun jvmRunMain(descriptor: NativeLaunchDescriptor): RunMainResult {
            calls += "runMain:" + descriptor.mainClass
            return RunMainResult(StrataStatus.OK, exitCode)
        }

        override fun jvmShutdown(): Int {
            calls += "jvmShutdown"
            return StrataStatus.OK
        }

        override fun abiVersion(): String = "0.3.0"
    }

    private val jreEntries = listOf(
        TarArchive.entry("jre/", "", type = '5'),
        TarArchive.entry("jre/bin/java", "jre"),
    )

    private fun installer(): JreInstaller = JreInstaller(
        filesDir,
        cacheDir,
        JreFetcher { _, destination, onBytes ->
            TarArchive.write(destination, jreEntries)
            onBytes(destination.length())
        },
    )

    private fun createInstance(id: String = "1.20.1") {
        val dir = File(gameRoot, "versions/$id").apply { mkdirs() }
        File(dir, "$id.jar").writeText("jar")
        File(dir, "$id.json").writeText(
            """
            {"id":"$id","assetIndex":{"id":"5"},
             "libraries":[{"name":"org.lwjgl:lwjgl:3.3.1","downloads":{"artifact":{"path":"org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar"}}}]}
            """.trimIndent(),
        )
        File(gameRoot, "libraries/org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar").apply {
            parentFile?.mkdirs()
            writeText("lib")
        }
    }

    private fun config(id: String = "1.20.1") = LaunchConfig(
        versionId = id,
        minecraftVersion = id,
        javaMajorVersion = 21,
        memoryMegabytes = 2048,
        rendererPath = RendererPath.PATH_A,
        account = AccountRef.Offline("Player"),
    )

    private fun backend(api: FakeApi, scope: CoroutineScope) = NativeStrataBackend(
        gameDirectory = GameDirectory(gameRoot),
        nativeLibraryDir = "/data/lib",
        filesDir = filesDir,
        cacheDir = cacheDir,
        apiLevel = 34,
        scope = scope,
        dispatcher = Dispatchers.Unconfined,
        api = api,
        jreInstaller = installer(),
        jreSource = JreSource("test-1", "https://example.invalid/jre.tar.xz", 0, ""),
    )

    @Test
    fun prepareBootsNothingAndPlansTheLaunch() = runBlocking {
        createInstance()
        val api = FakeApi()
        val backend = backend(api, this)
        val stages = mutableListOf<LaunchStage>()

        val ok = backend.prepare(config()) { stage, _ -> stages += stage }

        assertTrue(ok)
        assertEquals(listOf(LaunchStage.VERIFY_FILES, LaunchStage.PREPARE_JRE, LaunchStage.RESOLVE_LIBRARIES), stages.distinct())
        assertEquals(emptyList<String>(), api.calls)
    }

    @Test
    fun beginSessionRunsMainAndReportsTheExitCode() = runBlocking {
        createInstance()
        val api = FakeApi(exitCode = 0)
        val backend = backend(api, this)
        val events = mutableListOf<BackendEvent>()
        val collector = launch(Dispatchers.Unconfined) { backend.events.toList(events) }

        assertTrue(backend.prepare(config()) { _, _ -> })
        backend.beginSession()
        collector.cancel()

        assertEquals(listOf("runtimeInit", "jvmBoot:" + expectedClassPath(), "runMain:net.minecraft.client.main.Main", "jvmShutdown", "runtimeShutdown"), api.calls)
        assertTrue(events.any { it is BackendEvent.SurfaceAccepted })
        val ended = events.filterIsInstance<BackendEvent.SessionEnded>().single()
        assertEquals(0, ended.exitCode)
    }

    @Test
    fun missingInstanceFailsBeforeTouchingTheKernel() = runBlocking {
        val api = FakeApi()
        val backend = backend(api, this)
        val events = mutableListOf<BackendEvent>()
        val collector = launch(Dispatchers.Unconfined) { backend.events.toList(events) }

        assertFalse(backend.prepare(config("1.20.9")) { _, _ -> })
        collector.cancel()

        assertEquals(emptyList<String>(), api.calls)
        assertTrue(events.single() is BackendEvent.Failed)
    }

    @Test
    fun beginSessionBeforePrepareReportsFailure() = runBlocking {
        val backend = backend(FakeApi(), this)
        val events = mutableListOf<BackendEvent>()
        val collector = launch(Dispatchers.Unconfined) { backend.events.toList(events) }

        backend.beginSession()
        collector.cancel()

        assertTrue(events.single() is BackendEvent.Failed)
    }

    private fun expectedClassPath(): String {
        val library = File(gameRoot, "libraries/org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar").absolutePath
        val client = File(gameRoot, "versions/1.20.1/1.20.1.jar").absolutePath
        return listOf(library, client).joinToString(File.pathSeparator)
    }
}
