package com.strata.launcher.core.jni

/**
 * The blocking half of the Strata ABI, as plain Kotlin.
 *
 * [StrataNative] is the production implementation; tests substitute a fake so the call ordering
 * enforced by [StrataJvmSession] can be verified without the native library.
 */
interface StrataJvmApi {

    /** `stratum_runtime_init`. Call once per process. */
    fun runtimeInit(config: NativeRuntimeConfig): Int

    /** `stratum_runtime_shutdown`. */
    fun runtimeShutdown(): Int

    /** `stratum_jvm_boot`; fixes the classpath for the whole VM lifetime. */
    fun jvmBoot(config: NativeJvmConfig): Int

    /** `stratum_jvm_run_main_args`. Blocks until `main` returns. */
    fun jvmRunMain(descriptor: NativeLaunchDescriptor): RunMainResult

    /** `stratum_jvm_shutdown`; required before booting a second time in the same process. */
    fun jvmShutdown(): Int

    /** `stratum_runtime_abi_string`, or null when the library is unavailable. */
    fun abiVersion(): String?

    /**
     * Points the kernel log sink at [path] so its own lines land in the launcher trace.
     *
     * Returns 0 when the bridge opened the file, a negative status otherwise. The default does
     * nothing and reports success, so test fakes do not have to implement it.
     */
    fun startFileLog(path: String): Int = 0
}
