package io.github.adorexue.strata.launcher.core.backend

import android.util.Log
import android.view.Surface
import io.github.adorexue.strata.launcher.core.game.GameDirectory
import io.github.adorexue.strata.launcher.core.game.LwjglPack
import io.github.adorexue.strata.launcher.core.game.LwjglPackInstaller
import io.github.adorexue.strata.launcher.core.jni.NativeJvmConfig
import io.github.adorexue.strata.launcher.core.jni.NativeLaunchDescriptor
import io.github.adorexue.strata.launcher.core.jni.NativeRuntimeConfig
import io.github.adorexue.strata.launcher.core.jni.RunMainResult
import io.github.adorexue.strata.launcher.core.jni.StrataJvmApi
import io.github.adorexue.strata.launcher.core.jni.StrataJvmSession
import io.github.adorexue.strata.launcher.core.jni.StrataNative
import io.github.adorexue.strata.launcher.core.jni.StrataStatus
import io.github.adorexue.strata.launcher.core.jre.JreInstallResult
import io.github.adorexue.strata.launcher.core.jre.JreInstaller
import io.github.adorexue.strata.launcher.core.jre.JreSource
import io.github.adorexue.strata.launcher.core.launch.LaunchPlan
import io.github.adorexue.strata.launcher.core.launch.LaunchPlanBuilder
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import io.github.adorexue.strata.launcher.core.model.LaunchDescriptor
import io.github.adorexue.strata.launcher.core.model.LaunchStage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The real Strata backend: installs the JRE, builds the launch plan, boots one JVM through the JNI
 * bridge, runs `main` on a worker thread and reports the exit code.
 *
 * Every kernel call blocks, so all of them run on [dispatcher]. Only [events] crosses back to the
 * UI, and it stays low frequency: a handful of emissions per session, never per frame.
 */
class NativeStrataBackend(
    private val gameDirectory: GameDirectory,
    private val nativeLibraryDir: String,
    private val filesDir: File,
    private val cacheDir: File,
    private val apiLevel: Int,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val api: StrataJvmApi = StrataNative,
    private val jreInstaller: JreInstaller = JreInstaller(filesDir, cacheDir),
    private val jreSource: JreSource = JreInstaller.DEFAULT_SOURCE,
    /** Where the extracted `strata-lwjgl-pack` lives; null until the pack ships. */
    private val runtimePackRoot: File? = null,
) : StrataBackend {

    private val session = StrataJvmSession(api)
    private val eventBus = MutableSharedFlow<BackendEvent>(extraBufferCapacity = 16)

    @Volatile private var plan: LaunchPlan? = null
    @Volatile private var launchConfig: LaunchConfig? = null
    @Volatile private var jreDir: File? = null

    override val events: Flow<BackendEvent> = eventBus.asSharedFlow()

    override suspend fun prepare(config: LaunchConfig, report: (LaunchStage, Int) -> Unit): Boolean =
        withContext(dispatcher) {
            val normalized = config.normalized()
            launchConfig = normalized

            report(LaunchStage.VERIFY_FILES, 0)
            if (!normalized.isValid()) {
                publish(BackendEvent.Failed("launch config is incomplete"))
                return@withContext false
            }
            if (!gameDirectory.hasInstance(normalized.versionId)) {
                publish(BackendEvent.Failed("instance ${normalized.versionId} is not installed"))
                return@withContext false
            }
            report(LaunchStage.VERIFY_FILES, 100)

            report(LaunchStage.PREPARE_JRE, 0)
            val installed = jreInstaller.install(jreSource) { percent ->
                report(LaunchStage.PREPARE_JRE, percent.coerceIn(0, 100))
            }
            val resolvedJre = when (installed) {
                is JreInstallResult.Ready -> installed.jreDir
                is JreInstallResult.Failed -> {
                    publish(BackendEvent.Failed("JRE install failed (${installed.reason.name}): ${installed.detail}"))
                    return@withContext false
                }
            }
            jreDir = resolvedJre
            report(LaunchStage.PREPARE_JRE, 100)

            report(LaunchStage.RESOLVE_LIBRARIES, 0)
            val pack = readRuntimePack()
            val nativeDirs = buildList {
                add(nativeLibraryDir)
                pack?.let { addAll(copyNatives(it)) }
            }
            when (val built = LaunchPlanBuilder.build(normalized, gameDirectory, nativeDirs.joinToString(":"), pack?.jars.orEmpty())) {
                is LaunchPlanBuilder.Result.Ready -> {
                    plan = built.plan
                    built.plan.notes.take(40).forEach { note -> Log.i(TAG, "classpath: " + note) }
                    report(LaunchStage.RESOLVE_LIBRARIES, 100)
                    true
                }
                is LaunchPlanBuilder.Result.Unavailable -> {
                    publish(BackendEvent.Failed(built.reason))
                    false
                }
            }
        }

    override fun startSession(config: LaunchConfig) {
        // The VM is created when the surface arrives: booting earlier would build a JVM with nothing
        // to draw into if the progress activity is torn down first.
        launchConfig = config.normalized()
    }

    override fun attachSurface(surface: Surface) {
        // The surface itself is handed to the kernel's presenter; here it only marks the point where
        // a booted VM can draw, and therefore where `main` may start.
        beginSession()
    }

    override fun detachSurface() {
        // The kernel owns the surface; losing it does not by itself end the session.
    }

    override fun runMain(descriptor: LaunchDescriptor): Int {
        val result = session.runMain(
            NativeLaunchDescriptor(
                mainClass = descriptor.mainClass,
                argv = descriptor.argv,
                properties = descriptor.properties,
            ),
        )
        if (result.status != StrataStatus.OK) {
            throw IllegalStateException(
                "stratum_jvm_run_main_args: ${StrataStatus.describe(result.status)}",
            )
        }
        return result.exitCode
    }

    override fun shutdown() {
        scope.launch(dispatcher) {
            session.shutdown()
            clearSession()
        }
    }

    /** Surface-free half of [attachSurface], so the workflow can be unit-tested. */
    internal fun beginSession() {
        val readyPlan = plan ?: return failed("attachSurface before prepare")
        val readyJre = jreDir ?: return failed("JRE is not installed")
        val config = launchConfig ?: return failed("no launch config")
        publish(BackendEvent.SurfaceAccepted)
        scope.launch(dispatcher) { runSession(config, readyPlan, readyJre) }
    }

    private suspend fun runSession(config: LaunchConfig, readyPlan: LaunchPlan, jre: File) {
        val runtimeStatus = session.ensureRuntime(
            NativeRuntimeConfig(
                nativeLibraryDir = nativeLibraryDir,
                filesDir = filesDir.absolutePath,
                cacheDir = cacheDir.absolutePath,
                apiLevel = apiLevel,
            ),
        )
        if (runtimeStatus != StrataStatus.OK) {
            failed("stratum_runtime_init: ${StrataStatus.describe(runtimeStatus)}")
            return
        }
        val bootStatus = session.boot(
            NativeJvmConfig(
                jreDir = jre.absolutePath,
                classPath = readyPlan.classPath,
                maxHeapMb = config.memoryMegabytes,
                initialHeapMb = config.memoryMegabytes / 2,
            ),
        )
        if (bootStatus != StrataStatus.OK) {
            failed("stratum_jvm_boot: ${StrataStatus.describe(bootStatus)}")
            session.shutdown()
            clearSession()
            return
        }
        val result: RunMainResult = session.runMain(
            NativeLaunchDescriptor(
                mainClass = readyPlan.descriptor.mainClass,
                argv = readyPlan.descriptor.argv,
                properties = readyPlan.descriptor.properties,
            ),
        )
        if (result.status == StrataStatus.OK) {
            publish(BackendEvent.SessionEnded(result.exitCode))
        } else {
            failed("stratum_jvm_run_main_args: ${StrataStatus.describe(result.status)}")
        }
        session.shutdown()
        clearSession()
    }

    private fun readRuntimePack(): LwjglPack? {
        val root = runtimePackRoot ?: return null
        val pack = LwjglPackInstaller.read(root)
        if (!pack.isUsable) {
            Log.w(TAG, "LWJGL pack at " + root.path + " has no jars; the launch will likely fail on ClassNotFound")
            return null
        }
        Log.i(TAG, "LWJGL pack " + (pack.version ?: "?") + ": " + pack.jars.size + " jars, " + pack.natives.size + " natives")
        return pack
    }

    /**
     * Copies the pack's native libraries into the app's files directory and returns that directory.
     *
     * They cannot go into `nativeLibraryDir`: that path belongs to the installed APK and is not
     * written to at runtime. The kernel receives both directories through java.library.path.
     */
    private fun copyNatives(pack: LwjglPack): List<String> {
        if (pack.natives.isEmpty()) return emptyList()
        val target = File(filesDir, "natives/" + (pack.version ?: "lwjgl"))
        if (!target.isDirectory && !target.mkdirs()) {
            Log.w(TAG, "cannot create " + target.path + " for the LWJGL natives")
            return emptyList()
        }
        for (native in pack.natives) {
            val destination = File(target, native.name)
            if (destination.isFile && destination.length() == native.length()) continue
            runCatching { native.copyTo(destination, overwrite = true) }
                .onFailure { Log.w(TAG, "cannot copy " + native.name + ": " + it.message) }
        }
        return listOf(target.absolutePath)
    }

    private fun clearSession() {
        plan = null
        jreDir = null
    }

    private fun failed(message: String) {
        publish(BackendEvent.Failed(message))
    }

    private fun publish(event: BackendEvent) {
        eventBus.tryEmit(event)
    }

    private companion object {
        const val TAG = "StrataBackend"
    }
}
