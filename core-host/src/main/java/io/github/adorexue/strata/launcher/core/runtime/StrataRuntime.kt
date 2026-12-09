package io.github.adorexue.strata.launcher.core.runtime

import android.view.Surface
import io.github.adorexue.strata.launcher.core.backend.BackendEvent
import io.github.adorexue.strata.launcher.core.backend.StrataBackend
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import io.github.adorexue.strata.launcher.core.model.LaunchStage
import io.github.adorexue.strata.launcher.core.model.LaunchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Orchestrates one launch session: validates the config, drives the backend, and folds backend
 * events into a single [LaunchState] flow that the UI observes.
 *
 * Everything here is event driven and low frequency. The UI layer must never poll this class.
 */
class StrataRuntime(
    private val backend: StrataBackend,
    private val scope: CoroutineScope,
) {

    private val _state = MutableStateFlow<LaunchState>(LaunchState.Idle)
    val state: StateFlow<LaunchState> = _state.asStateFlow()

    private val _activeConfig = MutableStateFlow<LaunchConfig?>(null)
    val activeConfig: StateFlow<LaunchConfig?> = _activeConfig.asStateFlow()

    private var launchJob: Job? = null

    init {
        scope.launch {
            backend.events.collect { onBackendEvent(it) }
        }
    }

    fun launch(config: LaunchConfig) {
        if (_state.value.isActive) return

        val normalized = config.normalized()
        if (!normalized.isValid()) {
            _state.value = LaunchState.Failed(INVALID_CONFIG_MESSAGE)
            return
        }

        _activeConfig.value = normalized
        launchJob?.cancel()
        launchJob = scope.launch {
            _state.value = LaunchState.Preparing(LaunchStage.VERIFY_FILES, 0)
            val prepared = runCatching {
                backend.prepare(normalized) { stage, percent ->
                    _state.value = LaunchState.Preparing(stage, percent.coerceIn(0, LaunchStage.PROGRESS_MAX))
                }
            }.getOrElse { error ->
                _state.value = LaunchState.Failed(error.message ?: PREPARE_FAILED_MESSAGE)
                return@launch
            }
            if (!prepared) {
                _state.value = LaunchState.Failed(PREPARE_FAILED_MESSAGE)
                return@launch
            }
            _state.value = LaunchState.AwaitingSurface
            backend.startSession(normalized)
        }
    }

    /** Called from the SurfaceHolder callback of the activity that owns the game Surface. */
    fun onSurfaceCreated(surface: Surface) {
        val current = _state.value
        if (current is LaunchState.AwaitingSurface || current is LaunchState.Preparing) {
            backend.attachSurface(surface)
        }
    }

    fun onSurfaceDestroyed() {
        backend.detachSurface()
    }

    fun requestStop() {
        if (_state.value.isActive) backend.shutdown()
    }

    /** Returns the runtime to [LaunchState.Idle] once a session has ended, so it can launch again. */
    fun reset() {
        if (_state.value.isActive) return
        _state.value = LaunchState.Idle
        _activeConfig.value = null
    }

    private fun onBackendEvent(event: BackendEvent) {
        when (event) {
            is BackendEvent.Progress -> {
                val current = _state.value
                if (current is LaunchState.Preparing || current is LaunchState.AwaitingSurface) {
                    _state.value = LaunchState.Preparing(event.stage, event.percent.coerceIn(0, LaunchStage.PROGRESS_MAX))
                }
            }

            BackendEvent.SurfaceAccepted -> {
                val versionId = _activeConfig.value?.versionId ?: return
                _state.value = LaunchState.Running(versionId)
            }

            is BackendEvent.SessionEnded -> {
                val versionId = _activeConfig.value?.versionId.orEmpty()
                _state.value = LaunchState.Exited(versionId, event.exitCode)
            }

            is BackendEvent.Failed -> _state.value = LaunchState.Failed(event.message)
        }
    }

    private companion object {
        const val INVALID_CONFIG_MESSAGE = "Launch configuration is incomplete"
        const val PREPARE_FAILED_MESSAGE = "Strata runtime could not prepare the instance"
    }
}
