package com.strata.launcher.core.runtime

import android.view.Surface
import com.strata.launcher.core.backend.BackendEvent
import com.strata.launcher.core.backend.StrataBackend
import com.strata.launcher.core.log.LaunchTrace
import com.strata.launcher.core.model.LaunchConfig
import com.strata.launcher.core.model.LaunchStage
import com.strata.launcher.core.model.LaunchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Orchestrates one launch session: validates the config, drives the backend, and folds backend
 * events into a single [LaunchState] flow that the UI observes.
 *
 * Everything here is event driven and low frequency. The UI layer must never poll this class.
 *
 * The state machine is deliberately forgiving on the way in: a launch request that arrives while a
 * half-finished attempt is stuck in Preparing or AwaitingSurface discards that attempt instead of
 * silently returning, because a dead button with no message is the worst possible answer.
 */
class StrataRuntime(
    private val backend: StrataBackend,
    private val scope: CoroutineScope,
    private val trace: LaunchTrace? = null,
) {

    /** Why a launch request was not started. The UI maps it to a localized string. */
    enum class LaunchRejection { SESSION_RUNNING, INVALID_CONFIG }

    sealed interface LaunchOutcome {
        data object Started : LaunchOutcome
        data class Rejected(val reason: LaunchRejection) : LaunchOutcome
    }

    private val _state = MutableStateFlow<LaunchState>(LaunchState.Idle)
    val state: StateFlow<LaunchState> = _state.asStateFlow()

    private val _activeConfig = MutableStateFlow<LaunchConfig?>(null)
    val activeConfig: StateFlow<LaunchConfig?> = _activeConfig.asStateFlow()

    private var launchJob: Job? = null
    private var stopFallbackJob: Job? = null

    /** Set while an aborted attempt may still deliver trailing backend events; they are ignored. */
    private var abandoned: Boolean = false

    /**
     * A surface that arrived before the backend finished preparing. The activity creates its
     * SurfaceView immediately, while the JRE may still be downloading, so the callback routinely
     * fires first; handing it over too early used to fail the whole launch.
     */
    private var pendingSurface: Surface? = null

    init {
        scope.launch {
            backend.events.collect { onBackendEvent(it) }
        }
    }

    /**
     * Starts a session, or explains why it could not start.
     *
     * An attempt that is still preparing is dropped and restarted: the user pressed launch, so the
     * launcher does what they asked instead of refusing for the rest of the process lifetime.
     */
    fun launch(config: LaunchConfig): LaunchOutcome {
        val current = _state.value
        trace?.log(
            TAG,
            "launch requested: version=" + config.versionId +
                " minecraft=" + config.minecraftVersion +
                " java=" + config.javaMajorVersion +
                " memoryMb=" + config.memoryMegabytes +
                " renderer=" + config.rendererPath.id +
                " account=" + config.account.javaClass.simpleName +
                " state=" + current,
        )

        if (current.isActive) {
            if (current is LaunchState.Running) {
                trace?.log(TAG, "launch rejected: a session is already running")
                return LaunchOutcome.Rejected(LaunchRejection.SESSION_RUNNING)
            }
            trace?.log(TAG, "discarding the unfinished attempt in " + current + " before restarting")
            abortSession("restart")
        } else if (current !is LaunchState.Idle) {
            reset()
        }

        val normalized = config.normalized()
        if (!normalized.isValid()) {
            trace?.log(TAG, "launch rejected: config is incomplete")
            moveTo(LaunchState.Failed(INVALID_CONFIG_MESSAGE), "invalid config")
            return LaunchOutcome.Rejected(LaunchRejection.INVALID_CONFIG)
        }

        trace?.beginSession("launch " + normalized.versionId)
        abandoned = false
        _activeConfig.value = normalized
        launchJob?.cancel()
        launchJob = scope.launch prepareBlock@{
            moveTo(LaunchState.Preparing(LaunchStage.VERIFY_FILES, 0), "prepare started")
            val prepared = try {
                backend.prepare(normalized) { stage, percent ->
                    val clamped = percent.coerceIn(0, LaunchStage.PROGRESS_MAX)
                    moveTo(LaunchState.Preparing(stage, clamped), "stage " + stage)
                }
            } catch (error: Throwable) {
                trace?.log(TAG, "prepare threw", error)
                moveTo(LaunchState.Failed(error.message ?: PREPARE_FAILED_MESSAGE), "prepare threw")
                return@prepareBlock
            }
            if (!prepared) {
                trace?.log(TAG, "prepare reported failure")
                moveTo(LaunchState.Failed(PREPARE_FAILED_MESSAGE), "prepare failed")
                return@prepareBlock
            }
            moveTo(LaunchState.AwaitingSurface, "waiting for the surface")
            backend.startSession(normalized)
            val held = pendingSurface
            pendingSurface = null
            if (held != null) {
                trace?.log(TAG, "handing over the surface that arrived during prepare")
                backend.attachSurface(held)
            } else {
                trace?.log(TAG, "session handed to the backend; waiting for the surface callback")
            }
        }
        return LaunchOutcome.Started
    }

    /** Called from the SurfaceHolder callback of the activity that owns the game Surface. */
    fun onSurfaceCreated(surface: Surface) {
        val current = _state.value
        trace?.log(TAG, "surface created while state=" + current)
        when (current) {
            is LaunchState.AwaitingSurface -> backend.attachSurface(surface)
            is LaunchState.Preparing -> {
                trace?.log(TAG, "surface arrived before prepare finished; holding it")
                pendingSurface = surface
            }
            else -> trace?.log(TAG, "surface ignored in state " + current)
        }
    }

    fun onSurfaceDestroyed() {
        trace?.log(TAG, "surface destroyed while state=" + _state.value)
        pendingSurface = null
        backend.detachSurface()
    }

    /** Ends a running session. The backend answers with SessionEnded; see [scheduleStopFallback]. */
    fun requestStop() {
        if (!_state.value.isActive) {
            trace?.log(TAG, "requestStop ignored: state is " + _state.value)
            return
        }
        trace?.log(TAG, "requestStop: asking the backend to end the session in " + _state.value)
        backend.shutdown()
        scheduleStopFallback()
    }

    /** Drops a launch that never reached the game. Safe to call in any state. */
    fun abort() {
        abortSession("user abort")
    }

    /** What the launch screen does when the user backs out or taps cancel. */
    fun cancelSession() {
        if (_state.value is LaunchState.Running) {
            requestStop()
        } else {
            abortSession("cancelled before the game started")
        }
    }

    /** Returns the runtime to [LaunchState.Idle] once a session has ended, so it can launch again. */
    fun reset() {
        if (_state.value.isActive) return
        launchJob?.cancel()
        launchJob = null
        stopFallbackJob?.cancel()
        stopFallbackJob = null
        abandoned = false
        _activeConfig.value = null
        if (_state.value !is LaunchState.Idle) moveTo(LaunchState.Idle, "reset")
    }

    private fun abortSession(reason: String) {
        val current = _state.value
        trace?.log(TAG, "aborting the attempt in " + current + " (" + reason + ")")
        launchJob?.cancel()
        launchJob = null
        stopFallbackJob?.cancel()
        stopFallbackJob = null
        abandoned = true
        pendingSurface = null
        if (current.isActive) backend.shutdown()
        _activeConfig.value = null
        if (current !is LaunchState.Idle) moveTo(LaunchState.Idle, "aborted: " + reason)
    }

    /**
     * The backend normally answers a stop with SessionEnded. If it cannot (the kernel call already
     * returned, a scripted backend ignored it), the launcher must not sit in Running forever and
     * refuse every later launch.
     */
    private fun scheduleStopFallback() {
        stopFallbackJob?.cancel()
        stopFallbackJob = scope.launch {
            delay(STOP_FALLBACK_MILLIS)
            val current = _state.value
            if (current.isActive) {
                trace?.log(TAG, "no SessionEnded arrived; forcing " + current + " to Exited")
                moveTo(
                    LaunchState.Exited(_activeConfig.value?.versionId.orEmpty(), STOPPED_EXIT_CODE),
                    "stop fallback",
                )
            }
        }
    }

    private fun onBackendEvent(event: BackendEvent) {
        if (abandoned) {
            trace?.log(TAG, "ignoring a late backend event from an aborted attempt: " + event)
            return
        }
        when (event) {
            is BackendEvent.Progress -> {
                val current = _state.value
                if (current is LaunchState.Preparing || current is LaunchState.AwaitingSurface) {
                    val clamped = event.percent.coerceIn(0, LaunchStage.PROGRESS_MAX)
                    moveTo(LaunchState.Preparing(event.stage, clamped), "backend progress")
                }
            }

            BackendEvent.SurfaceAccepted -> {
                val versionId = _activeConfig.value?.versionId ?: return
                moveTo(LaunchState.Running(versionId), "surface accepted")
            }

            is BackendEvent.SessionEnded -> {
                val versionId = _activeConfig.value?.versionId.orEmpty()
                moveTo(LaunchState.Exited(versionId, event.exitCode), "session ended")
            }

            is BackendEvent.Failed -> moveTo(LaunchState.Failed(event.message), "backend failure")
        }
    }

    private fun moveTo(next: LaunchState, reason: String) {
        _state.value = next
        trace?.log(TAG, "state -> " + next + " (" + reason + ")")
    }

    private companion object {
        const val TAG = "Launch"
        const val INVALID_CONFIG_MESSAGE = "Launch configuration is incomplete"
        const val PREPARE_FAILED_MESSAGE = "Strata runtime could not prepare the instance"
        const val STOP_FALLBACK_MILLIS = 8_000L
        const val STOPPED_EXIT_CODE = -1
    }
}
