package io.github.adorexue.strata.launcher.core.launch

import io.github.adorexue.strata.launcher.core.model.LaunchDescriptor

/**
 * Everything the runtime needs to boot a JVM and run one instance's main class, resolved from disk.
 *
 * Splitting this out keeps the two binding moments explicit:
 * - [classPath] feeds `stratum_jvm_config.class_path` at `stratum_jvm_boot` time (JNI_CreateJavaVM);
 * - [descriptor] feeds `stratum_jvm_run_main_args` once the VM is up.
 */
data class LaunchPlan(
    val instanceId: String,
    val gameDir: String,
    val assetsDir: String,
    val assetIndexId: String,
    val classPath: String,
    val descriptor: LaunchDescriptor,
    /** How each class path entry was chosen; logged on the device to debug missing jars. */
    val notes: List<String> = emptyList(),
) {
    /** Jar count in [classPath], handy for progress text and for catching an empty class path early. */
    val classPathEntryCount: Int
        get() = if (classPath.isEmpty()) 0 else classPath.split(java.io.File.pathSeparator).size
}
