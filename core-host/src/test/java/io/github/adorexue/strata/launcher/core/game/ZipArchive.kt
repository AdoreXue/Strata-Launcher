package io.github.adorexue.strata.launcher.core.game

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds a zip in a test so the pack installer never needs a network or a real release. */
object ZipArchive {

    fun write(destination: File, entries: Map<String, ByteArray>) {
        destination.parentFile?.mkdirs()
        ZipOutputStream(destination.outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }
}
