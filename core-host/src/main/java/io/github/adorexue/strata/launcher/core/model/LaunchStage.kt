package io.github.adorexue.strata.launcher.core.model

/** Coarse launch stages. The UI maps them to a single status line, nothing is emitted per frame. */
enum class LaunchStage(val id: String) {
    VERIFY_FILES("verify_files"),
    RESOLVE_LIBRARIES("resolve_libraries"),
    PREPARE_JRE("prepare_jre"),
    START_JVM("start_jvm");

    companion object {
        const val PROGRESS_MAX = 100
    }
}
