package io.github.adorexue.strata.launcher.core.backend

import android.view.Surface
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import io.github.adorexue.strata.launcher.core.model.LaunchStage
import kotlinx.coroutines.flow.Flow

/**
 * The only seam between the launcher host layer and the Strata native runtime.
 *
 * Contract notes:
 * - [prepare] is suspending and reports coarse progress; it must never call back per frame.
 * - [attachSurface] hands the game Surface over once; the backend owns it until [detachSurface].
 * - Everything asynchronous comes back through [events], a low-frequency event stream.
 *
 * TODO(strata): implement this with the real Strata C ABI / plugin contract from the
 * strata-runtime repository (top.next.strata). The launcher must not grow backend logic.
 */
interface StrataBackend {
    val events: Flow<BackendEvent>

    suspend fun prepare(config: LaunchConfig, report: (LaunchStage, Int) -> Unit): Boolean

    fun startSession(config: LaunchConfig)

    fun attachSurface(surface: Surface)

    fun detachSurface()

    fun shutdown()
}

sealed interface BackendEvent {
    data class Progress(val stage: LaunchStage, val percent: Int) : BackendEvent

    data object SurfaceAccepted : BackendEvent

    data class SessionEnded(val exitCode: Int) : BackendEvent

    data class Failed(val message: String) : BackendEvent
}
