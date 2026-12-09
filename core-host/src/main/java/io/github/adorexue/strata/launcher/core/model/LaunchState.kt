package io.github.adorexue.strata.launcher.core.model

/** The single source of truth for the launch lifecycle, observed by the UI as a StateFlow. */
sealed interface LaunchState {
    data object Idle : LaunchState

    data class Preparing(val stage: LaunchStage, val progressPercent: Int) : LaunchState

    /** Files are ready and the JVM is being started; the game Surface is not attached yet. */
    data object AwaitingSurface : LaunchState

    data class Running(val versionId: String) : LaunchState

    data class Exited(val versionId: String, val exitCode: Int) : LaunchState

    data class Failed(val message: String) : LaunchState

    val isActive: Boolean
        get() = this is Preparing || this is AwaitingSurface || this is Running
}
