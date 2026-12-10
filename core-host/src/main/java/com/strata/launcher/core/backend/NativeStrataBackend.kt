package com.strata.launcher.core.backend

import android.util.Log
import android.view.Surface
import com.strata.launcher.core.game.GameDirectory
import com.strata.launcher.core.game.LwjglAssetInstaller
import com.strata.launcher.core.game.LwjglAssetSource
import com.strata.launcher.core.game.LwjglInstallResult
import com.strata.launcher.core.game.LwjglPack
import com.strata.launcher.core.game.LwjglPackInstaller
import com.strata.launcher.core.jni.NativeJvmConfig
import com.strata.launcher.core.jni.NativeLaunchDescriptor
import com.strata.launcher.core.jni.NativeRuntimeConfig
import com.strata.launcher.core.jni.RunMainResult
import com.strata.launcher.core.jni.StrataJvmApi
import com.strata.launcher.core.jni.StrataJvmSession
import com.strata.launcher.core.jni.StrataNative
import com.strata.launcher.core.jni.StrataStatus
import com.strata.launcher.core.jre.JreInstallResult
import com.strata.launcher.core.jre.JreInstaller
import com.strata.launcher.core.jre.JreSource
import com.strata.launcher.core.launch.LaunchPlan
import com.strata.launcher.core.launch.LaunchPlanBuilder
import com.strata.launcher.core.log.LaunchHeartbeat
import com.strata.launcher.core.log.LaunchTrace
import com.strata.launcher.core.model.LaunchConfig
import com.strata.launcher.core.model.LaunchDescriptor
import com.strata.launcher.core.model.LaunchStage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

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
    /** Injected by tests; production builds one below so its decisions reach the trace. */
    private val jreInstaller: JreInstaller? = null,
    private val jreSource: JreSource = JreInstaller.DEFAULT_SOURCE,
    /** LWJGL jars bundled in the APK's assets; the normal path. */
    private val lwjglAssets: LwjglAssetSource? = null,
    /** Fallback: a `strata-lwjgl-pack` archive already extracted on disk. */
    private val runtimePackRoot: File? = null,
    /** Launch trace: every native call and status is recorded, because a silent failure is useless. */
    private val trace: LaunchTrace? = null,
) : StrataBackend {

    /** True between SurfaceAccepted and the end of the session; [shutdown] reports the end. */
    @Volatile
    private var sessionActive: Boolean = false

    /** Ticks while `main` runs, so a silent stop can be told from a hang. Null between launches. */
    @Volatile
    private var heartbeat: LaunchHeartbeat? = null

    private val session = StrataJvmSession(api)

    private val installer: JreInstaller by lazy {
        jreInstaller ?: JreInstaller(filesDir, cacheDir, log = { line -> trace?.log(TAG, line) })
    }
    private val eventBus = MutableSharedFlow<BackendEvent>(extraBufferCapacity = 16)

    @Volatile private var plan: LaunchPlan? = null
    @Volatile private var launchConfig: LaunchConfig? = null
    @Volatile private var jreDir: File? = null

    override val events: Flow<BackendEvent> = eventBus.asSharedFlow()

    override suspend fun prepare(config: LaunchConfig, report: (LaunchStage, Int) -> Unit): Boolean =
        withContext(dispatcher) {
            val normalized = config.normalized()
            launchConfig = normalized
            trace?.log(TAG, "prepare: version=" + normalized.versionId + " memoryMb=" + normalized.memoryMegabytes)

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
            val installed = installer.install(jreSource) { percent ->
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
            trace?.log(TAG, "JRE ready at " + resolvedJre.absolutePath)
            report(LaunchStage.PREPARE_JRE, 100)

            report(LaunchStage.RESOLVE_LIBRARIES, 0)
            // Only nativeLibraryDir: the LWJGL .so files are in jniLibs with useLegacyPackaging, so
            // Android extracts them next to the kernel's own libGL/libglfw. A second directory would
            // only give LWJGL another place to search and the user another way to fail on device.
            val runtimeJars = resolveRuntimeJars()
            when (val built = LaunchPlanBuilder.build(normalized, gameDirectory, nativeLibraryDir, runtimeJars)) {
                is LaunchPlanBuilder.Result.Ready -> {
                    plan = built.plan
                    trace?.log(
                        TAG,
                        "plan ready: main=" + built.plan.descriptor.mainClass +
                            " argv=" + built.plan.descriptor.argv.size +
                            " props=" + built.plan.descriptor.properties.size +
                            " classpathEntries=" + built.plan.classPathEntryCount +
                            " assetIndex=" + built.plan.assetIndexId,
                    )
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
        val hadSession = sessionActive
        sessionActive = false
        // The activity is going away; a tick thread outliving it would only keep writing about a
        // process that no longer has a launch behind it.
        heartbeat?.stop("shutdown requested")
        heartbeat = null
        trace?.log(TAG, "shutdown requested (session active=" + hadSession + ")")
        scope.launch(dispatcher) {
            session.shutdown()
            clearSession()
            // Report the end even when the kernel never reached main: otherwise the state machine
            // would stay in Running and refuse every later launch.
            if (hadSession) publish(BackendEvent.SessionEnded(STOPPED_EXIT_CODE))
        }
    }

    /** Surface-free half of [attachSurface], so the workflow can be unit-tested. */
    internal fun beginSession() {
        val readyPlan = plan ?: return failed("attachSurface before prepare")
        val readyJre = jreDir ?: return failed("JRE is not installed")
        val config = launchConfig ?: return failed("no launch config")
        sessionActive = true
        trace?.log(TAG, "surface accepted; starting the session for " + config.versionId)
        publish(BackendEvent.SurfaceAccepted)
        scope.launch(dispatcher) { runSession(config, readyPlan, readyJre) }
    }

    private suspend fun runSession(config: LaunchConfig, readyPlan: LaunchPlan, jre: File) {
        attachNativeLog()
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
        trace?.log(TAG, "stratum_runtime_init -> " + StrataStatus.describe(runtimeStatus) + " abi=" + api.abiVersion())
        /* Straight through to JNI_CreateJavaVM, which is called with ignoreUnrecognized = false, so a
         * typo in these words fails the boot loudly instead of being dropped. They exist because a
         * fatal JVM fault before main's first line used to leave nothing behind: ErrorFile makes HotSpot
         * write a hs_err report with the faulting frame, and -UseSignalChaining keeps HotSpot's own
         * SIGSEGV handler instead of letting libjsig hand the signal to ART, which kills the process
         * silently. The class-init and class-load logs name the class the VM was initializing when it
         * stopped. Every word stays visible in the trace so any one can be reverted on its own. */
        val vmArgs = diagnosticVmArgs()
        trace?.log(TAG, "jvm vm_args(" + vmArgs.size + "): " + vmArgs.joinToString(" "))
        val bootStatus = session.boot(
            NativeJvmConfig(
                jreDir = jre.absolutePath,
                classPath = readyPlan.classPath,
                vmArgs = vmArgs,
                maxHeapMb = config.memoryMegabytes,
                initialHeapMb = config.memoryMegabytes / 2,
            ),
        )
        trace?.log(
            TAG,
            "stratum_jvm_boot -> " + StrataStatus.describe(bootStatus) +
                " jre=" + jre.absolutePath +
                " maxHeapMb=" + config.memoryMegabytes,
        )
        if (bootStatus != StrataStatus.OK) {
            failed("stratum_jvm_boot: ${StrataStatus.describe(bootStatus)}")
            session.shutdown()
            clearSession()
            return
        }
        logArgv(readyPlan.descriptor)
        /* A launch can end without an exit code and without a crash report: the trace stops on the
         * same line whether the process was killed or is merely stuck, and only the heartbeat tells
         * those apart. It starts on this thread so no adoption work happens between the last argument
         * and the first tick. */
        val beat = startHeartbeat()
        val result: RunMainResult
        try {
            result = session.runMain(
                NativeLaunchDescriptor(
                    mainClass = readyPlan.descriptor.mainClass,
                    argv = readyPlan.descriptor.argv,
                    properties = readyPlan.descriptor.properties,
                ),
            )
        } catch (error: Throwable) {
            beat?.stop("runMain threw " + error.javaClass.name + ": " + error.message)
            heartbeat = null
            throw error
        }
        beat?.stop()
        heartbeat = null
        trace?.log(TAG, "heartbeat stopped: " + (beat?.path ?: "not started"))
        trace?.log(TAG, "stratum_jvm_run_main_args -> " + StrataStatus.describe(result.status) + " exit=" + result.exitCode)
        if (result.status == StrataStatus.OK) {
            publish(BackendEvent.SessionEnded(result.exitCode))
        } else {
            failed("stratum_jvm_run_main_args: ${StrataStatus.describe(result.status)}")
        }
        session.shutdown()
        clearSession()
    }

    /**
     * The diagnostic vm_args, in the order they are handed to the VM.
     *
     * Every file they name lives next to the trace mirror when this build has one, which is the
     * directory a user would already look in after a failed launch.
     *
     * The class-init and class-load logs answer a failure that leaves nothing else behind: the VM
     * prints "reading the static main method" and then dies inside `GetStaticMethodID`, which
     * initializes the main class first. Whichever class last entered `<clinit>` in init.log is where
     * it stopped, even when the process dies without a hs_err report.
     */
    private fun diagnosticVmArgs(): List<String> = listOf(
        "-XX:ErrorFile=" + errorFilePattern(),
        "-XX:-UseSignalChaining",
        "-Xlog:class+init=info:file=" + diagnosticLog("init.log"),
        "-Xlog:class+load=info:file=" + diagnosticLog("cload.log"),
    )

    /**
     * Starts the liveness ticks beside the other diagnostics, or returns null when the directory is
     * not writable. Nothing here can fail the launch: a heartbeat that is missing only costs evidence.
     */
    private fun startHeartbeat(): LaunchHeartbeat? {
        val beat = LaunchHeartbeat(File(diagnosticDirectory(), HEARTBEAT_FILE))
        beat.start()
        if (!beat.isRunning) {
            trace?.log(TAG, "heartbeat could not be written to " + beat.path)
            return null
        }
        heartbeat = beat
        return beat
    }

    /** `hs_err_<pid>.log` beside the mirror, so every crashed launch leaves its own report. */
    private fun errorFilePattern(): String {
        return File(diagnosticDirectory(), "hs_err_%p.log").absolutePath
    }

    /** One of the VM's own log files, named beside the mirror. */
    private fun diagnosticLog(name: String): String {
        return File(diagnosticDirectory(), name).absolutePath
    }

    private fun diagnosticDirectory(): File {
        val mirror = trace?.mirrorPath
        return mirror?.let { path -> File(path).parentFile } ?: File(DEFAULT_LOG_DIRECTORY)
    }

    /**
     * Records argv element by element before the kernel hands it to `main`.
     *
     * `NewStringUTF` aborts the VM when a byte sequence is not valid modified UTF-8, and a shell-quoted
     * word pasted into a username field is exactly how that happens. Values are truncated and control
     * characters are escaped, because the point is to spot a bad byte, not to copy the argument.
     */
    private fun logArgv(descriptor: LaunchDescriptor) {
        descriptor.argv.forEachIndexed { index, argument ->
            trace?.log(TAG, "argv[" + index + "] " + describeArgument(argument))
        }
    }

    private fun describeArgument(argument: String): String {
        val escaped = buildString {
            argument.take(ARGUMENT_LOG_LIMIT).forEach { character ->
                append(if (character.isISOControl()) String.format(Locale.US, "\\u%04x", character.code) else character.toString())
            }
        }
        val truncated = if (argument.length > ARGUMENT_LOG_LIMIT) "..." else ""
        return "'" + escaped + truncated + "' (" + argument.length + " chars)"
    }

    /**
     * The LWJGL module jars, from the APK's assets when the build shipped them, otherwise from an
     * extracted pack on disk. Empty when neither exists, which leaves the launch to fail with a
     * plain ClassNotFound instead of a launcher-specific error.
     */
    private fun resolveRuntimeJars(): List<File> {
        val assets = lwjglAssets
        if (assets != null) {
            when (val installed = LwjglAssetInstaller.install(assets, File(filesDir, "lwjgl/jars"))) {
                is LwjglInstallResult.Ready -> {
                    Log.i(TAG, "LWJGL jars from assets: " + installed.pack.jars.size)
                    return installed.pack.jars
                }
                is LwjglInstallResult.Failed -> Log.w(TAG, "bundled LWJGL jars unusable: " + installed.reason)
            }
        }
        return readRuntimePack()?.jars.orEmpty()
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

    /** Points the kernel log sink at the current trace file so native lines land beside ours. */
    private fun attachNativeLog() {
        val file = trace?.currentFile() ?: return
        val status = api.startFileLog(file.absolutePath)
        if (status != 0) Log.w(TAG, "kernel log sink refused " + file.absolutePath + ": " + StrataStatus.describe(status))
        val mirrorPath = trace?.mirrorPath
        if (mirrorPath != null) {
            val mirrorStatus = api.startMirrorLog(mirrorPath)
            if (mirrorStatus != 0) {
                trace?.log(TAG, "kernel mirror log refused " + mirrorPath + ": " + StrataStatus.describe(mirrorStatus))
            }
            /* The JVM prints uncaught stack traces to fd 2, which is /dev/null on Android; put them
             * beside the trace so a failing main explains itself. */
            val javaLog = File(mirrorPath).parentFile?.let { parent -> File(parent, "java.log") }
            if (javaLog != null) {
                val stdioStatus = api.redirectStdio(javaLog.absolutePath)
                trace?.log(TAG, "jvm stdio -> " + javaLog.absolutePath + " (" + StrataStatus.describe(stdioStatus) + ")")
            }
        }
    }

    private fun clearSession() {
        plan = null
        jreDir = null
        sessionActive = false
    }

    private fun failed(message: String) {
        trace?.log(TAG, "failed: " + message)
        publish(BackendEvent.Failed(message))
    }

    private fun publish(event: BackendEvent) {
        eventBus.tryEmit(event)
    }

    private companion object {
        const val ARGUMENT_LOG_LIMIT = 96

        /** Written beside the trace mirror; the file name the log is read under after a launch. */
        const val HEARTBEAT_FILE = "heartbeat.log"
        const val DEFAULT_LOG_DIRECTORY = "/storage/emulated/0/Strata/logs"
        const val TAG = "StrataBackend"
        const val STOPPED_EXIT_CODE = -1
    }
}
