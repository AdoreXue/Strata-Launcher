package io.github.adorexue.strata.launcher.core.model

/**
 * Launcher-side mirror of `stratum_launch_desc` from the Strata ABI (1.0.0).
 *
 * The mapping to C is one to one:
 * - [mainClass] -> `main_class`
 * - [argv] -> `argv` / `argc` (a Java `String[]` passed straight to the game's `main`)
 * - [properties] -> `prop_keys` / `prop_values`, applied by the kernel with
 *   `System.setProperty` before `main` runs, i.e. the equivalent of `-Dkey=value`
 *
 * `struct_size`, `desc_version`, `flags` and `reserved0` are filled by the JNI layer when the
 * struct is built, so they are not modelled here. Iteration order of [properties] is the order of
 * the paired key/value arrays, so callers that care should pass a `LinkedHashMap`.
 */
data class LaunchDescriptor(
    val mainClass: String,
    val argv: List<String> = emptyList(),
    val properties: Map<String, String> = emptyMap(),
) {
    val argc: Int get() = argv.size

    val propCount: Int get() = properties.size

    fun isValid(): Boolean = mainClass.isNotBlank() &&
        properties.keys.none { it.isBlank() }

    companion object {
        /** Value the JNI layer writes into `desc_version`. */
        const val DESC_VERSION = 1
    }
}
