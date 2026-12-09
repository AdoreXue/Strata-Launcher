package io.github.adorexue.strata.launcher.core.backend

import android.view.Surface
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import io.github.adorexue.strata.launcher.core.model.LaunchDescriptor
import io.github.adorexue.strata.launcher.core.model.LaunchStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Deterministic stand-in for the Strata runtime so the launcher UI can be built and tested before
 * the native backend is wired in. It walks the same state machine the real backend will drive.
 *
 * TODO(strata): delete this class once [StrataBackend] is implemented on top of the Strata ABI.
 */
class PlaceholderStrataBackend(
    private val scope: CoroutineScope,
    private val stageDelayMillis: Long = 350L,
) : StrataBackend {

    private val _events = MutableSharedFlow<BackendEvent>(
        replay = 0,
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val events: Flow<BackendEvent> = _events.asSharedFlow()

    private var sessionJob: Job? = null

    @Volatile
    private var running: Boolean = false

    override suspend fun prepare(config: LaunchConfig, report: (LaunchStage, Int) -> Unit): Boolean {
        val steps = listOf(
            LaunchStage.VERIFY_FILES to 25,
            LaunchStage.RESOLVE_LIBRARIES to 55,
            LaunchStage.PREPARE_JRE to 80,
            LaunchStage.START_JVM to 95,
        )
        for ((stage, percent) in steps) {
            delay(stageDelayMillis)
            report(stage, percent)
        }
        return true
    }

    override fun startSession(config: LaunchConfig) {
        if (running) return
        running = true
        sessionJob = scope.launch {
            _events.emit(BackendEvent.Progress(LaunchStage.START_JVM, LaunchStage.PROGRESS_MAX))
        }
    }

    override fun attachSurface(surface: Surface) {
        if (!running) return
        scope.launch { _events.emit(BackendEvent.SurfaceAccepted) }
    }

    override fun detachSurface() {
        // The placeholder keeps the session alive across Surface loss, like a real GL path B swap.
    }

    /**
     * Stand-in for `stratum_jvm_run_main_args`: it validates what the real bridge will validate and
     * returns a clean exit code without starting anything.
     */
    override fun runMain(descriptor: LaunchDescriptor): Int {
        require(descriptor.mainClass.isNotBlank()) {
            "stratum_jvm_run_main_args: main_class must not be blank"
        }
        require(descriptor.isValid()) {
            "stratum_jvm_run_main_args: invalid launch descriptor (blank property key)"
        }
        return EXIT_CODE_USER_QUIT
    }

    override fun shutdown() {
        if (!running) return
        running = false
        sessionJob?.cancel()
        sessionJob = null
        scope.launch { _events.emit(BackendEvent.SessionEnded(EXIT_CODE_USER_QUIT)) }
    }

    private companion object {
        const val EXIT_CODE_USER_QUIT = 0
    }
}
