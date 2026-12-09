package io.github.adorexue.strata.launcher.core.jni

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrataJvmSessionTest {

    private class RecordingApi(private val bootStatus: Int = StrataStatus.OK) : StrataJvmApi {
        val calls = mutableListOf<String>()

        override fun runtimeInit(config: NativeRuntimeConfig): Int {
            calls += "runtimeInit"
            return StrataStatus.OK
        }

        override fun runtimeShutdown(): Int {
            calls += "runtimeShutdown"
            return StrataStatus.OK
        }

        override fun jvmBoot(config: NativeJvmConfig): Int {
            calls += "jvmBoot"
            return bootStatus
        }

        override fun jvmRunMain(descriptor: NativeLaunchDescriptor): RunMainResult {
            calls += "runMain"
            return RunMainResult(StrataStatus.OK, 0)
        }

        override fun jvmShutdown(): Int {
            calls += "jvmShutdown"
            return StrataStatus.OK
        }

        override fun abiVersion(): String = "0.3.0"
    }

    private val runtimeConfig = NativeRuntimeConfig("/lib", "/files", "/cache", 34)
    private val jvmConfig = NativeJvmConfig("/jre", "a.jar:b.jar")
    private val descriptor = NativeLaunchDescriptor("net.minecraft.client.main.Main", listOf("--version", "1.20.1"))

    @Test
    fun bootBeforeRuntimeInitIsRefused() {
        val api = RecordingApi()
        val status = StrataJvmSession(api).boot(jvmConfig)
        assertEquals(StrataStatus.NOT_INITIALIZED, status)
        assertEquals(emptyList<String>(), api.calls)
    }

    @Test
    fun runtimeInitHappensOnce() {
        val api = RecordingApi()
        val session = StrataJvmSession(api)
        session.ensureRuntime(runtimeConfig)
        session.ensureRuntime(runtimeConfig)
        assertEquals(listOf("runtimeInit"), api.calls)
        assertTrue(session.isRuntimeReady)
    }

    @Test
    fun runMainBeforeBootIsRefused() {
        val api = RecordingApi()
        val session = StrataJvmSession(api)
        session.ensureRuntime(runtimeConfig)
        val result = session.runMain(descriptor)
        assertEquals(StrataStatus.NOT_INITIALIZED, result.status)
        assertEquals(StrataJvmSession.NO_EXIT_CODE, result.exitCode)
        assertFalse(result.isSuccess)
    }

    @Test
    fun happyPathFollowsAbiOrder() {
        val api = RecordingApi()
        val session = StrataJvmSession(api)
        session.ensureRuntime(runtimeConfig)
        assertEquals(StrataStatus.OK, session.boot(jvmConfig))
        assertEquals(StrataStatus.OK, session.runMain(descriptor).status)
        assertEquals(StrataStatus.OK, session.shutdown())
        assertEquals(listOf("runtimeInit", "jvmBoot", "runMain", "jvmShutdown", "runtimeShutdown"), api.calls)
    }

    @Test
    fun shutdownTwiceDoesNotTouchTheRuntimeAgain() {
        val api = RecordingApi()
        val session = StrataJvmSession(api)
        session.ensureRuntime(runtimeConfig)
        session.boot(jvmConfig)
        session.shutdown()
        assertEquals(StrataStatus.OK, session.shutdown())
        assertEquals(listOf("runtimeInit", "jvmBoot", "jvmShutdown", "runtimeShutdown"), api.calls)
    }

    @Test
    fun failedBootLeavesSessionUnbooted() {
        val api = RecordingApi(bootStatus = StrataStatus.IO)
        val session = StrataJvmSession(api)
        session.ensureRuntime(runtimeConfig)
        assertEquals(StrataStatus.IO, session.boot(jvmConfig))
        assertFalse(session.isBooted)
        assertFalse(session.runMain(descriptor).isSuccess)
    }
}
