package io.github.adorexue.strata.launcher.core.jni

/**
 * Enforces the lifetime rules of the Strata ABI in one place.
 *
 * The runtime allows exactly one `stratum_runtime_init`, one `stratum_jvm_boot` per VM, any
 * number of `stratum_jvm_run_main_args` calls between boot and shutdown, and requires
 * `stratum_jvm_shutdown` before another boot. Callers (the launch coordinator, the overlay) should not
 * track that state themselves; they go through this object, which keeps it and answers with an ABI status
 * code from the same vocabulary the native side uses.
 *
 * Every method blocks: [StrataJvmApi.jvmRunMain] returns only when `main` does. Always call from a worker
 * thread, never from the main thread.
 */
class StrataJvmSession(private val api: StrataJvmApi) {

    private var runtimeReady = false
    private var booted = false

    val isRuntimeReady: Boolean get() = runtimeReady

    val isBooted: Boolean get() = booted

    /** Initialises the runtime once; later calls are no-ops that report success. */
    @Synchronized
    fun ensureRuntime(config: NativeRuntimeConfig): Int {
        if (runtimeReady) return StrataStatus.OK
        val status = api.runtimeInit(config)
        if (status == StrataStatus.OK) {
            runtimeReady = true
        }
        return status
    }

    /** Boots the JVM. Fails with [StrataStatus.NOT_INITIALIZED] before [ensureRuntime]. */
    @Synchronized
    fun boot(config: NativeJvmConfig): Int {
        if (!runtimeReady) return StrataStatus.NOT_INITIALIZED
        if (booted) return StrataStatus.ALREADY_INITIALIZED
        val status = api.jvmBoot(config)
        if (status == StrataStatus.OK) {
            booted = true
        }
        return status
    }

    /** Runs `main`. Without a booted VM this refuses instead of letting the kernel fail. */
    @Synchronized
    fun runMain(descriptor: NativeLaunchDescriptor): RunMainResult =
        if (booted) {
            api.jvmRunMain(descriptor)
        } else {
            RunMainResult(StrataStatus.NOT_INITIALIZED, NO_EXIT_CODE)
        }

    /** Tears the VM down and then the runtime; safe to call twice. */
    @Synchronized
    fun shutdown(): Int {
        var status = StrataStatus.OK
        if (booted) {
            status = api.jvmShutdown()
            if (status == StrataStatus.OK) {
                booted = false
            }
        }
        if (runtimeReady) {
            val runtimeStatus = api.runtimeShutdown()
            if (status == StrataStatus.OK) status = runtimeStatus
            if (runtimeStatus == StrataStatus.OK) {
                runtimeReady = false
            }
        }
        return status
    }

    companion object {
        /** Exit code used when `main` never ran, mirroring the bridge's default. */
        const val NO_EXIT_CODE: Int = -1
    }
}
