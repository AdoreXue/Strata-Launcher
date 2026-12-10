package com.strata.launcher.core.log

import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Append-only launch trace written with plain java.io: no logging dependency, one file per launch,
 * one line per event, every line flushed.
 *
 * The launcher fails hardest right after a native call, so a buffered tail would lose exactly the
 * lines worth having. A second, user-visible mirror is optional: when all-files access is missing the
 * mirror simply stays closed and the private file keeps working.
 *
 * Thread safe: the UI thread, coroutines on the IO dispatcher and native log callbacks all write here.
 */
class LaunchTrace(
    private val logDirectory: File,
    val mirrorFile: File? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val lock = Any()
    private val fileStamp = SimpleDateFormat(FILE_STAMP_PATTERN, Locale.US)
    private val lineStamp = SimpleDateFormat(LINE_STAMP_PATTERN, Locale.US)

    @Volatile
    private var enabled: Boolean = true

    private var sessionFile: File? = null
    private var writer: BufferedWriter? = null
    private var mirror: BufferedWriter? = null
    private var mirrorRetryAt: Long = 0L

    val isEnabled: Boolean get() = enabled

    /** Turning the trace off closes the writers; turning it back on reopens the current file. */
    fun setEnabled(value: Boolean) {
        synchronized(lock) {
            if (enabled == value) return
            enabled = value
            if (!value) closeWritersLocked()
        }
    }

    /**
     * Rotates to a fresh file so one launch cannot be confused with the previous one, and records
     * [reason] as the first line. Returns the new file, or null while the trace is disabled.
     */
    fun beginSession(reason: String): File? {
        synchronized(lock) {
            closeWritersLocked()
            if (!enabled) return null
            runCatching { if (!logDirectory.isDirectory) logDirectory.mkdirs() }
            val now = clock()
            val stamp = fileStamp.format(Date(now))
            var candidate = File(logDirectory, FILE_PREFIX + stamp + FILE_SUFFIX)
            var index = 1
            while (candidate.exists()) {
                candidate = File(logDirectory, FILE_PREFIX + stamp + "-" + index + FILE_SUFFIX)
                index += 1
            }
            sessionFile = candidate
            writer = openWriterLocked(candidate)
            writeLineLocked(now, TAG_SESSION, "begin session: " + reason)
            return candidate
        }
    }

    fun log(tag: String, message: String) {
        write(tag, message, null)
    }

    fun log(tag: String, message: String, error: Throwable?) {
        write(tag, message, error)
    }

    fun currentFile(): File? = synchronized(lock) { sessionFile }

    fun currentPath(): String? = currentFile()?.absolutePath

    /** Where the user-visible mirror lives, or null when this build has no mirror at all. */
    val mirrorPath: String? get() = mirrorFile?.absolutePath

    /** Newest first, so an export can fall back to the previous launch if this one died mid-write. */
    fun recentFiles(limit: Int = 10): List<File> {
        val files = runCatching {
            logDirectory.listFiles { file ->
                file.isFile && file.name.startsWith(FILE_PREFIX) && file.name.endsWith(FILE_SUFFIX)
            }?.sortedByDescending { it.lastModified() } ?: emptyList()
        }.getOrDefault(emptyList())
        return files.take(limit)
    }

    /** The file to hand to the share sheet: the live one when it exists, otherwise the newest. */
    fun exportFile(): File? {
        val current = currentFile()
        if (current != null && current.isFile && current.length() > 0L) return current
        return recentFiles(1).firstOrNull()
    }

    fun close() {
        synchronized(lock) { closeWritersLocked() }
    }

    private fun write(tag: String, message: String, error: Throwable?) {
        if (!enabled) return
        synchronized(lock) {
            val now = clock()
            ensureWriterLocked()
            writeLineLocked(now, tag, message)
            if (error != null) {
                val buffer = StringWriter()
                error.printStackTrace(PrintWriter(buffer))
                buffer.toString().lineSequence()
                    .filter { it.isNotBlank() }
                    .forEach { frame -> writeLineLocked(now, TAG_STACK, frame.trim()) }
            }
        }
    }

    private fun ensureWriterLocked() {
        if (writer != null) return
        val existing = sessionFile
        val file = if (existing != null) {
            existing
        } else {
            runCatching { if (!logDirectory.isDirectory) logDirectory.mkdirs() }
            val created = File(
                logDirectory,
                FILE_PREFIX + fileStamp.format(Date(clock())) + FILE_SUFFIX,
            )
            sessionFile = created
            created
        }
        writer = openWriterLocked(file)
    }

    private fun writeLineLocked(now: Long, tag: String, message: String) {
        val prefix = lineStamp.format(Date(now)) + " [" + tag + "] "
        message.lineSequence().forEach { line ->
            val rendered = prefix + line
            writer?.let { out ->
                runCatching {
                    out.write(rendered)
                    out.newLine()
                    out.flush()
                }
            }
            mirrorWriterLocked(now)?.let { out ->
                runCatching {
                    out.write(rendered)
                    out.newLine()
                    out.flush()
                }
            }
        }
    }

    /** Opens the mirror lazily and backs off for a while when the location is not writable yet. */
    private fun mirrorWriterLocked(now: Long): BufferedWriter? {
        val target = mirrorFile ?: return null
        mirror?.let { return it }
        if (now < mirrorRetryAt) return null
        val opened = runCatching {
            target.parentFile?.let { parent -> if (!parent.isDirectory) parent.mkdirs() }
            BufferedWriter(FileWriter(target, true))
        }.getOrNull()
        if (opened == null) {
            mirrorRetryAt = now + MIRROR_RETRY_MILLIS
            return null
        }
        mirror = opened
        return opened
    }

    private fun openWriterLocked(file: File): BufferedWriter? =
        runCatching { BufferedWriter(FileWriter(file, true)) }.getOrNull()

    private fun closeWritersLocked() {
        writer?.let { out -> runCatching { out.flush(); out.close() } }
        writer = null
        mirror?.let { out -> runCatching { out.flush(); out.close() } }
        mirror = null
    }

    private companion object {
        const val FILE_PREFIX = "launch-"
        const val FILE_SUFFIX = ".log"
        const val FILE_STAMP_PATTERN = "yyyyMMdd-HHmmss"
        const val LINE_STAMP_PATTERN = "yyyy-MM-dd HH:mm:ss.SSS"
        const val TAG_SESSION = "session"
        const val TAG_STACK = "stack"
        const val MIRROR_RETRY_MILLIS = 30_000L
    }
}
