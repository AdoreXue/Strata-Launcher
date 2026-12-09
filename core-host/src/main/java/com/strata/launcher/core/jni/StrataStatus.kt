package com.strata.launcher.core.jni

/** `stratum_status` values the Strata runtime returns, plus the two the bridge can add itself. */
object StrataStatus {
    const val OK = 0

    const val INVALID_ARGUMENT = -1
    const val NOT_INITIALIZED = -2
    const val ALREADY_INITIALIZED = -3
    const val UNSUPPORTED = -4
    const val IO = -5
    const val OUT_OF_MEMORY = -6
    const val ABI_MISMATCH = -7
    const val STALE_HANDLE = -8
    const val PLATFORM = -9
    const val PLUGIN_REJECTED = -10
    const val TIMEOUT = -11
    const val INVALID_HANDLE = -12

    /** `libstrata.so` is missing from the APK; the runtime has not been shipped in this build. */
    const val LIBRARY_MISSING = -100

    /** `libstrata.so` is loaded but does not export the expected C ABI. */
    const val SYMBOL_MISSING = -101

    /** The bridge could not open the launch log file for the kernel log sink. */
    const val LOG_FILE_UNAVAILABLE = -102

    fun describe(status: Int): String = when (status) {
        OK -> "ok"
        INVALID_ARGUMENT -> "invalid argument"
        NOT_INITIALIZED -> "runtime not initialized"
        ALREADY_INITIALIZED -> "runtime already initialized"
        UNSUPPORTED -> "unsupported"
        IO -> "io error"
        OUT_OF_MEMORY -> "out of memory"
        ABI_MISMATCH -> "abi mismatch"
        STALE_HANDLE -> "stale handle"
        PLATFORM -> "platform error"
        PLUGIN_REJECTED -> "plugin rejected"
        TIMEOUT -> "timeout"
        INVALID_HANDLE -> "invalid handle"
        LIBRARY_MISSING -> "libstrata.so is not in this build"
        SYMBOL_MISSING -> "libstrata.so does not export the stratum_* symbols"
        LOG_FILE_UNAVAILABLE -> "the launch log file could not be opened"
        else -> "unknown status $status"
    }
}
