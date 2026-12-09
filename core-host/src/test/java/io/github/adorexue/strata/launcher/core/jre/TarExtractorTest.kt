package io.github.adorexue.strata.launcher.core.jre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

class TarExtractorTest {

    private val target = Files.createTempDirectory("tar").toFile()

    private fun extract(entries: List<ByteArray>): Int =
        ByteArrayInputStream(TarArchive.xz(entries)).let { stream ->
            org.tukaani.xz.XZInputStream(stream).use { TarExtractor.extract(it, target) }
        }

    @Test
    fun writesFilesAndDirectories() {
        val count = extract(
            listOf(
                TarArchive.entry("a/", "", type = '5'),
                TarArchive.entry("a/b.txt", "hello"),
                TarArchive.entry("a/deep/c.txt", "deeper"),
            ),
        )

        assertEquals(3, count)
        assertEquals("hello", File(target, "a/b.txt").readText())
        assertEquals("deeper", File(target, "a/deep/c.txt").readText())
    }

    @Test
    fun keepsTheExecutableBit() {
        extract(listOf(TarArchive.entry("bin/java", "binary", mode = 0b111_101_101)))
        assertTrue(File(target, "bin/java").canExecute())
    }

    @Test
    fun skipsPaxMetadataEntries() {
        val count = extract(
            listOf(
                TarArchive.entry("PaxHeader", "12 comment=hi\n", type = 'x'),
                TarArchive.entry("real.txt", "payload"),
            ),
        )

        assertEquals(1, count)
        assertEquals("payload", File(target, "real.txt").readText())
    }

    @Test(expected = IOException::class)
    fun refusesAbsoluteEntryNames() {
        extract(listOf(TarArchive.entry("/etc/passwd", "nope")))
    }

    @Test(expected = IOException::class)
    fun refusesDoubledSlashesInEntryNames() {
        extract(listOf(TarArchive.entry("//etc/passwd", "nope")))
    }

    @Test(expected = IOException::class)
    fun refusesEntriesThatEscapeTheDirectory() {
        extract(listOf(TarArchive.entry("../escape.txt", "nope")))
    }
}
