package io.github.adorexue.strata.launcher.core.jre

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

/**
 * Minimal USTAR reader: enough for the OpenJDK release tarballs and nothing more.
 *
 * It handles regular files, directories, symlinks and hard links, skips GNU/PAX metadata
 * blocks, and refuses any entry whose path escapes the target directory. Entry permissions
 * come from the header so `jre/bin/java` stays executable.
 */
object TarExtractor {

    private const val BLOCK = 512L

    private class Entry(val name: String, val mode: Int, val size: Long, val type: Char, val linkName: String)

    /** @return number of entries written: files, directories, and links. */
    fun extract(input: InputStream, target: File): Int {
        require(target.isDirectory || target.mkdirs()) { "cannot create ${target.path}" }
        val root = target.canonicalFile
        val header = ByteArray(BLOCK.toInt())
        var written = 0
        while (true) {
            val read = readFully(input, header)
            if (read == 0) break
            if (read < header.size) throw IOException("truncated tar header")
            if (header.all { it == 0.toByte() }) break
            var entry = parseHeader(header)
            when (entry.type) {
                'x', 'g', 'L', 'K' -> {
                    skipExactly(input, entry.size)
                    skipExactly(input, paddingFor(entry.size, entry.type))
                    continue
                }
            }
            val destination = resolveWithin(root, entry.name)
            when (entry.type) {
                '5' -> {
                    if (!destination.isDirectory && !destination.mkdirs()) {
                        throw IOException("cannot create directory ${entry.name}")
                    }
                    written++
                }
                '2' -> {
                    destination.parentFile?.mkdirs()
                    createSymlink(destination, entry.linkName)
                    written++
                }
                '1' -> {
                    val source = resolveWithin(root, entry.linkName)
                    destination.parentFile?.mkdirs()
                    Files.createLink(destination.toPath(), source.toPath())
                    written++
                }
                else -> {
                    destination.parentFile?.mkdirs()
                    destination.outputStream().use { out -> copyExactly(input, out, entry.size) }
                    destination.setExecutable(entry.mode and 0b001_001_001 != 0, false)
                    written++
                }
            }
            skipExactly(input, paddingFor(entry.size, entry.type))
        }
        return written
    }

    private fun paddingFor(size: Long, type: Char): Long {
        if (type == '5' || type == '2' || type == '1') return 0L
        val remainder = size % BLOCK
        return if (remainder == 0L) 0L else BLOCK - remainder
    }

    private fun parseHeader(block: ByteArray): Entry {
        val name = readString(block, 0, 100)
        val prefix = readString(block, 345, 155)
        val fullName = if (prefix.isEmpty()) name else "$prefix/$name"
        val mode = readOctal(block, 100, 8).toInt()
        val size = readSize(block)
        val typeByte = block[156].toInt().toChar()
        val type = if (typeByte == ' ' || typeByte == '\u0000') '0' else typeByte
        val linkName = readString(block, 157, 100)
        if (fullName.isBlank()) throw IOException("tar entry without a name")
        // Absolute names and doubled slashes are the two other shapes an archive uses to escape
        // its target directory; refuse them before anything touches the filesystem.
        if (fullName.startsWith("/") || fullName.startsWith("//") || fullName.contains("//")) {
            throw IOException("tar entry has an absolute path: $fullName")
        }
        return Entry(fullName, mode, size, type, linkName)
    }

    /** Octal size, or GNU base-256 when the high bit of the first byte is set. */
    private fun readSize(block: ByteArray): Long {
        if (block[124].toInt() and 0x80 != 0) {
            var value = (block[124].toInt() and 0x7f).toLong()
            for (index in 125 until 136) {
                value = (value shl 8) or (block[index].toInt() and 0xff).toLong()
            }
            return value
        }
        return readOctal(block, 124, 12)
    }

    private fun readOctal(block: ByteArray, offset: Int, length: Int): Long {
        var value = 0L
        var started = false
        for (index in offset until offset + length) {
            val byte = block[index].toInt() and 0xff
            if (byte in '0'.code..'7'.code) {
                value = value * 8 + (byte - '0'.code)
                started = true
            } else if (byte == 0 || byte == ' '.code) {
                if (started) break
            } else {
                throw IOException("bad octal digit in tar header")
            }
        }
        return value
    }

    private fun readString(block: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && block[end] != 0.toByte()) end++
        return String(block, offset, end - offset, Charsets.UTF_8)
    }

    private fun resolveWithin(root: File, name: String): File {
        val candidate = File(root, name).canonicalFile
        val rootPath = root.path + File.separator
        if (candidate.path != root.path && !candidate.path.startsWith(rootPath)) {
            throw IOException("tar entry escapes the target directory: $name")
        }
        return candidate
    }

    private fun createSymlink(link: File, target: String) {
        if (target.startsWith("/")) throw IOException("tar symlink points outside the archive: $target")
        if (link.exists()) return
        runCatching { Files.createSymbolicLink(link.toPath(), File(target).toPath()) }
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return total
    }

    private fun copyExactly(input: InputStream, out: java.io.OutputStream, size: Long) {
        val buffer = ByteArray(64 * 1024)
        var remaining = size
        while (remaining > 0) {
            val chunk = minOf(remaining, buffer.size.toLong()).toInt()
            val read = input.read(buffer, 0, chunk)
            if (read < 0) throw IOException("truncated tar entry")
            out.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun skipExactly(input: InputStream, size: Long) {
        var remaining = size
        val buffer = ByteArray(64 * 1024)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
            if (read < 0) throw IOException("truncated tar stream")
            remaining -= read
        }
    }
}
