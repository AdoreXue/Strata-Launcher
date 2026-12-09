package com.strata.launcher.core.runtime

import com.strata.launcher.core.backend.BackendEvent
import com.strata.launcher.core.backend.StrataBackend
import com.strata.launcher.core.model.AccountRef
import com.strata.launcher.core.model.LaunchConfig
import com.strata.launcher.core.model.LaunchStage
import com.strata.launcher.core.model.LaunchState
import com.strata.launcher.core.model.RendererPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The state machine is what used to deadlock: a launch that was never cleaned up left the runtime
 * active and every later tap on "launch" returned silently. These cases pin the recovery paths.
 */
class StrataRuntimeTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private class FakeBackend : StrataBackend {
        private val bus = MutableSharedFlow<BackendEvent>(extraBufferCapacity = 16)
        override val events: Flow<BackendEvent> = bus.asSharedFlow()
        var prepareCalls = 0
        var startCalls = 0
        var shutdownCalls = 0
        var prepareSucceeds = true

        override suspend fun prepare(config: LaunchConfig, report: (LaunchStage, Int) -> Unit): Boolean {
            prepareCalls += 1
            report(LaunchStage.VERIFY_FILES, 40)
            return prepareSucceeds
        }

        override fun startSession(config: LaunchConfig) {
            startCalls += 1
        }

        override fun attachSurface(surface: android.view.Surface) = Unit

        override fun detachSurface() = Unit

        override fun runMain(descriptor: com.strata.launcher.core.model.LaunchDescriptor): Int = 0

        override fun shutdown() {
            shutdownCalls += 1
        }

        fun emit(event: BackendEvent) {
            bus.tryEmit(event)
        }
    }

    private fun config(versionId: String = "1.20.1") = LaunchConfig(
        versionId = versionId,
        minecraftVersion = "1.20.1",
        javaMajorVersion = 17,
        memoryMegabytes = 2048,
        rendererPath = RendererPath.PATH_A,
        account = AccountRef.Offline("Steve"),
    )

    @Test
    fun launchReachesAwaitingSurfaceThenRunning() = runBlocking {
        val backend = FakeBackend()
        val runtime = StrataRuntime(backend, scope)

        assertEquals(StrataRuntime.LaunchOutcome.Started, runtime.launch(config()))
        assertEquals(LaunchState.AwaitingSurface, runtime.state.value)
        assertEquals(1, backend.startCalls)

        backend.emit(BackendEvent.SurfaceAccepted)
        assertEquals(LaunchState.Running("1.20.1"), runtime.state.value)
    }

    @Test
    fun launchingWhileRunningIsRejectedInsteadOfSilentlyIgnored() = runBlocking {
        val backend = FakeBackend()
        val runtime = StrataRuntime(backend, scope)
        runtime.launch(config())
        backend.emit(BackendEvent.SurfaceAccepted)

        val outcome = runtime.launch(config())
        assertEquals(
            StrataRuntime.LaunchOutcome.Rejected(StrataRuntime.LaunchRejection.SESSION_RUNNING),
            outcome,
        )
        assertEquals(1, backend.prepareCalls)
    }

    @Test
    fun cancelWhilePreparingReturnsToIdleAndAllowsANewLaunch() = runBlocking {
        val backend = FakeBackend()
        val runtime = StrataRuntime(backend, scope)
        runtime.launch(config())
        assertEquals(LaunchState.AwaitingSurface, runtime.state.value)

        runtime.cancelSession()
        assertTrue(runtime.state.value is LaunchState.Idle)
        assertEquals(1, backend.shutdownCalls)

        // The bug in the field: after a cancelled attempt the button did nothing.
        assertEquals(StrataRuntime.LaunchOutcome.Started, runtime.launch(config()))
        assertEquals(2, backend.prepareCalls)
    }

    @Test
    fun aStuckAttemptIsRestartedByTheNextLaunch() = runBlocking {
        val backend = FakeBackend()
        val runtime = StrataRuntime(backend, scope)
        runtime.launch(config())
        assertEquals(LaunchState.AwaitingSurface, runtime.state.value)

        // No surface ever arrives, the user taps launch again.
        assertEquals(StrataRuntime.LaunchOutcome.Started, runtime.launch(config()))
        assertEquals(2, backend.prepareCalls)
        assertTrue(runtime.state.value is LaunchState.Preparing || runtime.state.value is LaunchState.AwaitingSurface)
    }

    @Test
    fun aFailedSessionCanBeLaunchedAgain() = runBlocking {
        val backend = FakeBackend()
        val runtime = StrataRuntime(backend, scope)
        runtime.launch(config())
        backend.emit(BackendEvent.Failed("kernel said no"))
        assertEquals(LaunchState.Failed("kernel said no"), runtime.state.value)

        assertEquals(StrataRuntime.LaunchOutcome.Started, runtime.launch(config()))
        assertEquals(2, backend.prepareCalls)
    }

    @Test
    fun requestStopEndsOnTheBackendEvent() = runBlocking {
        val backend = FakeBackend()
        val runtime = StrataRuntime(backend, scope)
        runtime.launch(config())
        backend.emit(BackendEvent.SurfaceAccepted)

        runtime.requestStop()
        assertEquals(1, backend.shutdownCalls)

        backend.emit(BackendEvent.SessionEnded(0))
        assertEquals(LaunchState.Exited("1.20.1", 0), runtime.state.value)
    }

    @Test
    fun anIncompleteConfigIsRejectedWithAVisibleState() = runBlocking {
        val backend = FakeBackend()
        val runtime = StrataRuntime(backend, scope)

        val outcome = runtime.launch(config(versionId = "  "))
        assertEquals(
            StrataRuntime.LaunchOutcome.Rejected(StrataRuntime.LaunchRejection.INVALID_CONFIG),
            outcome,
        )
        assertTrue(runtime.state.value is LaunchState.Failed)
        assertEquals(0, backend.prepareCalls)
    }

    @Test
    fun prepareFailureLeavesTheRuntimeIdleEnoughToRetry() = runBlocking {
        val backend = FakeBackend().apply { prepareSucceeds = false }
        val runtime = StrataRuntime(backend, scope)

        runtime.launch(config())
        assertTrue(runtime.state.value is LaunchState.Failed)

        backend.prepareSucceeds = true
        assertEquals(StrataRuntime.LaunchOutcome.Started, runtime.launch(config()))
        assertEquals(2, backend.prepareCalls)
    }
}
