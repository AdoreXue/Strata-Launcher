package com.strata.launcher.core.log

import android.os.Process
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A "still alive" line every two seconds, written from a thread of its own.
 *
 * A launch that dies without an exit code and without a report leaves one question behind: did the
 * process end, or did it only stop making progress? The trace stops at the same line either way, so
 * that question cannot be answered from it. This file can: as long as lines keep appearing the
 * process is alive, and the moment they stop is the moment it ended.
 *
 * Strictly a bystander. The thread only formats a line and appends it; it calls no kernel function
 * and touches no JVM state, so its silence means the process is gone rather than the VM being busy.
 * Every write is flushed and every failure is swallowed: a diagnostic that could itself crash the
 * launch would be worse than no diagnostic at all.
 */
class LaunchHeartbeat(
    private val file: File,
    private val intervalMillis: Long = DEFAULT_INTERVAL_MILLIS,
    private val pid: () -> Int = Process::myPid,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val lock = Any()
    private val stamp = SimpleDateFormat(LINE_STAMP_PATTERN, Locale.US)

    private var writer: BufferedWriter? = null
    private var thread: Thread? = null
    private var startedAt: Long = 0L

    @Volatile
    private var running: Boolean = false

    /** True while the tick thread runs; [stop] is the only way back to false. */
    val isRunning: Boolean get() = running

    /** Where the lines go, for the trace. */
    val path: String get() = file.absolutePath

    /**
     * Truncates [file] and starts ticking. Does nothing when the file cannot be opened, which is the
     * normal case on a host build and harmless on a device where the directory is missing.
     */
    fun start() {
        synchronized(lock) {
            if (running) return
            val opened = runCatching {
                file.parentFile?.let { parent -> if (!parent.isDirectory) parent.mkdirs() }
                BufferedWriter(FileWriter(file, false))
            }.getOrNull() ?: return
            writer = opened
            running = true
            startedAt = clock()
            writeLocked(
                "begin: " + stamp.format(Date(startedAt)) +
                    " heartbeat every " + intervalMillis + " ms pid=" + pid(),
            )
            val worker = Thread({ loop() }, THREAD_NAME)
            worker.isDaemon = true
            thread = worker
            worker.start()
        }
    }

    /**
     * Stops the thread and records why, which is the one line worth reading after a launch: it says
     * `main` returned rather than the process being killed mid-launch.
     */
    fun stop(reason: String = RETURNED_REASON) {
        val worker: Thread?
        synchronized(lock) {
            if (!running) return
            running = false
            worker = thread
            thread = null
        }
        worker?.interrupt()
        worker?.let { stopping ->
            runCatching { stopping.join(JOIN_MILLIS) }
        }
        synchronized(lock) {
            writeLocked("final: " + stamp.format(Date(clock())) + " " + reason)
            val open = writer
            writer = null
            open?.let { out -> runCatching { out.flush(); out.close() } }
        }
    }

    private fun loop() {
        while (running) {
            val now = clock()
            val line = stamp.format(Date(now)) + " alive pid=" + pid() + " elapsed=" + (now - startedAt) / 1000L
            synchronized(lock) { writeLocked(line) }
            try {
                Thread.sleep(intervalMillis)
            } catch (interrupted: InterruptedException) {
                return
            }
        }
    }

    private fun writeLocked(line: String) {
        val out = writer ?: return
        runCatching {
            out.write(line)
            out.newLine()
            out.flush()
        }
    }

    private companion object {
        const val THREAD_NAME = "strata-heartbeat"
        const val DEFAULT_INTERVAL_MILLIS = 2_000L
        const val JOIN_MILLIS = 1_000L
        const val LINE_STAMP_PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSSXXX"
        const val RETURNED_REASON = "runMain returned"
    }
}
