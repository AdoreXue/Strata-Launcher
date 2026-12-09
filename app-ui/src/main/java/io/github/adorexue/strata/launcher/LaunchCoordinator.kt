package io.github.adorexue.strata.launcher

import android.content.Context
import android.content.Intent
import io.github.adorexue.strata.launcher.core.model.LaunchState
import io.github.adorexue.strata.launcher.core.runtime.StrataRuntime
import io.github.adorexue.strata.launcher.core.settings.LauncherSettings
import io.github.adorexue.strata.launcher.overlay.GameOverlayService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application-scoped observer of the launch lifecycle.
 *
 * It is the only place that touches the overlay service, and it never touches a View: the UI
 * activities simply render [StrataRuntime.state] while they are visible and stop collecting as
 * soon as they leave STARTED.
 */
class LaunchCoordinator(
    private val context: Context,
    private val runtime: StrataRuntime,
    private val settings: LauncherSettings,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch {
            runtime.state.collect { onStateChanged(it) }
        }
    }

    private fun onStateChanged(state: LaunchState) {
        when (state) {
            is LaunchState.Running -> {
                if (settings.state.value.overlayEnabled) {
                    GameOverlayService.start(context)
                } else {
                    GameOverlayService.stop(context)
                }
            }

            is LaunchState.Exited, is LaunchState.Failed -> {
                GameOverlayService.stop(context)
                bringLauncherForward()
            }

            LaunchState.Idle, is LaunchState.Preparing, is LaunchState.AwaitingSurface -> Unit
        }
    }

    /**
     * The launcher moves its own task to the back once the game runs, so bring it forward again
     * when the session ends. Holding the overlay permission keeps this start allowed.
     */
    private fun bringLauncherForward() {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        runCatching { context.startActivity(intent) }
    }
}
