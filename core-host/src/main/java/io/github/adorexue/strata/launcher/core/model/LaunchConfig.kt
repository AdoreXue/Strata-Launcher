package io.github.adorexue.strata.launcher.core.model

/**
 * Immutable launch request handed from the UI layer to [io.github.adorexue.strata.launcher.core.runtime.StrataRuntime].
 *
 * The launcher never scales this object with per-frame data: progress and lifecycle are reported
 * back as coarse, event-driven states.
 */
data class LaunchConfig(
    val versionId: String,
    val minecraftVersion: String,
    val javaMajorVersion: Int,
    val memoryMegabytes: Int,
    val rendererPath: RendererPath,
    val account: AccountRef,
) {
    fun normalized(): LaunchConfig = copy(
        memoryMegabytes = memoryMegabytes.coerceIn(MIN_MEMORY_MB, MAX_MEMORY_MB),
        javaMajorVersion = if (javaMajorVersion in SUPPORTED_JAVA_VERSIONS) javaMajorVersion else DEFAULT_JAVA_MAJOR,
    )

    fun isValid(): Boolean = versionId.isNotBlank() && account.displayName.isNotBlank()

    companion object {
        const val MIN_MEMORY_MB = 512
        const val MAX_MEMORY_MB = 8192
        const val DEFAULT_MEMORY_MB = 2048
        const val DEFAULT_JAVA_MAJOR = 17
        val SUPPORTED_JAVA_VERSIONS = listOf(8, 17, 21)
    }
}
