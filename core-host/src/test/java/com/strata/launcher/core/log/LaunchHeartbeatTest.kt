package com.strata.launcher.core.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LaunchHeartbeatTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun heartbeat(intervalMillis: Long = 20L): Pair<File, LaunchHeartbeat> {
        val file = File(temporaryFolder.newFolder("logs"), "heartbeat.log")
        return file to LaunchHeartbeat(file, intervalMillis = intervalMillis, pid = { 4242 })
    }

    @Test
    fun startRecordsBeginAndTicksWithThePid() {
        val (file, beat) = heartbeat()
        beat.start()
        Thread.sleep(120L)
        beat.stop()
        val lines = file.readLines()
        assertTrue(lines.first().startsWith("begin: "))
        assertTrue(lines.first().contains("pid=4242"))
        val alive = lines.filter { it.contains(" alive pid=4242 elapsed=") }
        assertTrue(alive.isNotEmpty())
    }

    @Test
    fun stopWritesTheFinalLineAndEndsTheTicks() {
        val (file, beat) = heartbeat()
        beat.start()
        Thread.sleep(60L)
        beat.stop()
        assertFalse(beat.isRunning)
        val afterStop = file.readLines().size
        val last = file.readLines().last()
        assertTrue(last.startsWith("final: "))
        assertTrue(last.endsWith("runMain returned"))
        Thread.sleep(80L)
        assertEquals(afterStop, file.readLines().size)
    }

    @Test
    fun stopIsSafeBeforeStartAndTwice() {
        val (file, beat) = heartbeat()
        beat.stop()
        assertFalse(file.exists())
        beat.start()
        beat.stop()
        beat.stop()
        assertEquals(1, file.readLines().count { it.startsWith("final: ") })
    }

    @Test
    fun startTruncatesThePreviousLaunch() {
        val (file, first) = heartbeat()
        file.parentFile?.mkdirs()
        file.writeText("stale line\n")
        first.start()
        first.stop()
        assertFalse(file.readLines().any { it == "stale line" })
    }
}
