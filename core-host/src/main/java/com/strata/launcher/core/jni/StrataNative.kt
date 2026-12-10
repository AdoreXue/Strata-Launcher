package com.strata.launcher.core.jni

/**
 * Kotlin facade over the self-built JNI bridge (libstrata_jni.so).
 *
 * Loading order matters: `libstrata.so` is loaded first so the bridge can resolve the `stratum_*`
 * symbols against the already-mapped library. When the runtime library is absent (a build without the
 * Strata artefact) every call returns [StrataStatus.LIBRARY_MISSING] instead of throwing, so the
 * launcher can show a readable error.
 */
object StrataNative : StrataJvmApi {

    private const val RUNTIME_LIBRARY = "strata"
    private const val BRIDGE_LIBRARY = "strata_jni"

    private val loadError: String? by lazy {
        runCatching {
            System.loadLibrary(RUNTIME_LIBRARY)
            System.loadLibrary(BRIDGE_LIBRARY)
        }.exceptionOrNull()?.let { error -> error.message ?: error.javaClass.simpleName }
    }

    val isAvailable: Boolean get() = loadError == null

    /** Why the bridge could not be loaded, or null when it is usable. */
    val unavailableReason: String? get() = loadError

    override fun runtimeInit(config: NativeRuntimeConfig): Int = guarded {
        nativeRuntimeInit(
            config.nativeLibraryDir,
            config.filesDir,
            config.cacheDir,
            config.apiLevel,
        )
    }

    /**
     * The kernel's `stratum_runtime_shutdown` returns `void`, so the bridge can only report whether
     * the call was made at all: `StrataStatus.OK` means the symbol existed, not that every native
     * resource was released. Failure statuses therefore never come from this function.
     */
    override fun runtimeShutdown(): Int = guarded { nativeRuntimeShutdown() }

    override fun jvmBoot(config: NativeJvmConfig): Int = guarded {
        nativeJvmBoot(
            config.jreDir,
            config.classPath,
            config.vmArgs.toTypedArray(),
            config.maxHeapMb,
            config.initialHeapMb,
            config.activeProcessors,
        )
    }

    /** Blocks the calling thread until `main` returns. Callers must use a worker thread. */
    override fun jvmRunMain(descriptor: NativeLaunchDescriptor): RunMainResult {
        if (!isAvailable) {
            return RunMainResult(StrataStatus.LIBRARY_MISSING, -1)
        }
        val exitCode = IntArray(1) { -1 }
        val status = nativeJvmRunMainArgs(
            descriptor.mainClass,
            descriptor.argv.toTypedArray(),
            descriptor.propertyKeys.toTypedArray(),
            descriptor.propertyValues.toTypedArray(),
            exitCode,
        )
        return RunMainResult(status, exitCode[0])
    }

    override fun jvmShutdown(): Int = guarded { nativeJvmShutdown() }

    /** Attaches the kernel log sink to [path]; the bridge keeps one FILE* per process. */
    override fun startFileLog(path: String): Int = guarded { nativeStartFileLog(path) }

    /** Copies the kernel log lines into the user-visible mirror as well. Empty path closes it. */
    override fun startMirrorLog(path: String): Int = guarded { nativeStartMirrorLog(path) }

    /** Sends the process stdout/stderr to [path]; call before jvmBoot. */
    override fun redirectStdio(path: String): Int = guarded { nativeRedirectStdio(path) }

    /** ABI version reported by the runtime, e.g. `"0.3.0"`, or null when unavailable. */
    override fun abiVersion(): String? = if (isAvailable) nativeAbiString() else null

    private inline fun guarded(block: () -> Int): Int =
        if (isAvailable) {
            runCatching(block).getOrElse { StrataStatus.LIBRARY_MISSING }
        } else {
            StrataStatus.LIBRARY_MISSING
        }

    private external fun nativeRuntimeInit(
        nativeLibraryDir: String,
        filesDir: String,
        cacheDir: String,
        apiLevel: Int,
    ): Int

    private external fun nativeRuntimeShutdown(): Int

    private external fun nativeJvmBoot(
        jreDir: String,
        classPath: String,
        vmArgs: Array<String>,
        maxHeapMb: Int,
        initialHeapMb: Int,
        activeProcessors: Int,
    ): Int

    private external fun nativeJvmRunMainArgs(
        mainClass: String,
        argv: Array<String>,
        propertyKeys: Array<String>,
        propertyValues: Array<String>,
        outExitCode: IntArray,
    ): Int

    private external fun nativeJvmShutdown(): Int

    private external fun nativeStartFileLog(path: String): Int

    private external fun nativeStartMirrorLog(path: String): Int

    private external fun nativeRedirectStdio(path: String): Int

    private external fun nativeAbiString(): String?
}

/** `stratum_runtime_config`. */
data class NativeRuntimeConfig(
    val nativeLibraryDir: String,
    val filesDir: String,
    val cacheDir: String,
    val apiLevel: Int,
)

/** `stratum_jvm_config`. */
data class NativeJvmConfig(
    val jreDir: String,
    val classPath: String,
    val vmArgs: List<String> = emptyList(),
    val maxHeapMb: Int = 0,
    val initialHeapMb: Int = 0,
    val activeProcessors: Int = 0,
)

/** `stratum_launch_desc` flattened into parallel arrays for the bridge. */
data class NativeLaunchDescriptor(
    val mainClass: String,
    val argv: List<String> = emptyList(),
    val properties: Map<String, String> = emptyMap(),
) {
    val propertyKeys: List<String> get() = properties.keys.toList()
    val propertyValues: List<String> get() = properties.values.toList()
}

/** Result of `stratum_jvm_run_main_args`: transport status plus the exit code of `main`. */
data class RunMainResult(val status: Int, val exitCode: Int) {
    val isSuccess: Boolean get() = status == StrataStatus.OK
}
