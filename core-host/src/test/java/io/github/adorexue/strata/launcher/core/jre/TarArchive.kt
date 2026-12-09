package io.github.adorexue.strata.launcher.core.jre

import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/** Builds in-memory `.tar.xz` archives so extraction can be tested without a network or a real JRE. */
object TarArchive {

    fun entry(name: String, content: String, mode: Int = 0b111_101_101, type: Char = '0', link: String = ""): ByteArray {
        val data = content.toByteArray()
        val header = ByteArray(512)
        put(header, 0, name)
        putOctal(header, 100, 8, mode.toLong())
        putOctal(header, 108, 8, 0)
        putOctal(header, 116, 8, 0)
        putOctal(header, 124, 12, data.size.toLong())
        putOctal(header, 136, 12, 0)
        header[156] = type.code.toByte()
        put(header, 157, link)
        put(header, 257, "ustar")
        put(header, 263, "00")
        for (index in 148 until 156) header[index] = ' '.code.toByte()
        var checksum = 0
        for (byte in header) checksum += byte.toInt() and 0xff
        putOctal(header, 148, 8, checksum.toLong())
        val padding = if (data.size % 512 == 0) 0 else 512 - data.size % 512
        return header + data + ByteArray(padding)
    }

    /** @return xz-compressed tar bytes. */
    fun xz(entries: List<ByteArray>): ByteArray {
        val tar = entries.fold(ByteArrayOutputStream()) { out, entry ->
            out.write(entry)
            out
        }.toByteArray()
        val sink = ByteArrayOutputStream()
        XZOutputStream(sink, LZMA2Options()).use { it.write(tar) }
        return sink.toByteArray()
    }

    fun write(file: File, entries: List<ByteArray>) {
        file.parentFile?.mkdirs()
        file.writeBytes(xz(entries))
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(file.readBytes())
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun put(header: ByteArray, offset: Int, value: String) {
        val bytes = value.toByteArray()
        bytes.copyInto(header, offset, 0, minOf(bytes.size, 100))
    }

    private fun putOctal(header: ByteArray, offset: Int, length: Int, value: Long) {
        val text = value.toString(8).padStart(length - 1, '0')
        val bytes = text.toByteArray()
        bytes.copyInto(header, offset, 0, minOf(bytes.size, length - 1))
        header[offset + length - 1] = 0
    }
}
