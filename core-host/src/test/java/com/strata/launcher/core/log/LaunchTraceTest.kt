package com.strata.launcher.core.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LaunchTraceTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun newTrace(mirror: File? = null): LaunchTrace {
        val directory = temporaryFolder.newFolder("logs")
        return LaunchTrace(logDirectory = directory, mirrorFile = mirror)
    }

    @Test
    fun beginSessionCreatesAFileStartingWithTheReason() {
        val trace = newTrace()
        val file = trace.beginSession("launch 1.20.1")
        assertNotNull(file)
        assertTrue(file!!.isFile)
        val lines = file.readLines()
        assertTrue(lines.first().contains("begin session: launch 1.20.1"))
        trace.close()
    }

    @Test
    fun logWritesOneFlushedLinePerMessage() {
        val trace = newTrace()
        val file = trace.beginSession("launch 1.20.1")!!
        trace.log("Launch", "state -> Preparing")
        val lines = file.readLines()
        assertEquals(2, lines.size)
        assertTrue(lines[1].contains("[Launch]"))
        assertTrue(lines[1].contains("state -> Preparing"))
        trace.close()
    }

    @Test
    fun throwableStackTraceIsWrittenLineByLine() {
        val trace = newTrace()
        val file = trace.beginSession("launch")!!
        trace.log("Launch", "prepare threw", IllegalStateException("boom"))
        val stackLines = file.readLines().filter { it.contains("[stack]") }
        assertTrue(stackLines.isNotEmpty())
        assertTrue(stackLines.first().contains("IllegalStateException"))
        trace.close()
    }

    @Test
    fun disabledTraceWritesNothingAndExportsTheOlderFile() {
        val trace = newTrace()
        val first = trace.beginSession("launch one")!!
        trace.log("Launch", "first line")
        trace.close()
        trace.setEnabled(false)
        assertFalse(trace.isEnabled)
        assertNull(trace.beginSession("launch two"))
        assertEquals(first.absolutePath, trace.exportFile()?.absolutePath)
    }

    @Test
    fun recentFilesAreNewestFirst() {
        val trace = newTrace()
        val older = trace.beginSession("launch one")!!
        older.setLastModified(1_000L)
        val newer = trace.beginSession("launch two")!!
        newer.setLastModified(2_000L)
        val files = trace.recentFiles()
        assertEquals(newer.name, files.first().name)
        assertTrue(files.any { it.name == older.name })
        trace.close()
    }

    @Test
    fun mirrorReceivesTheSameLines() {
        val mirror = File(temporaryFolder.root, "shared/launcher.log")
        val trace = newTrace(mirror)
        trace.beginSession("launch 1.20.1")
        trace.log("Launch", "mirrored")
        trace.close()
        assertTrue(mirror.isFile)
        assertTrue(mirror.readText().contains("mirrored"))
    }
}
