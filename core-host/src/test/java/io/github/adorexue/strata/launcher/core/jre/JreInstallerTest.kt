package io.github.adorexue.strata.launcher.core.jre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class JreInstallerTest {

    private val filesDir = Files.createTempDirectory("files").toFile()
    private val cacheDir = Files.createTempDirectory("cache").toFile()

    private val archiveEntries = listOf(
        TarArchive.entry("jre/", "", type = '5'),
        TarArchive.entry("jre/bin/", "", type = '5'),
        TarArchive.entry("jre/bin/java", "#!/bin/sh\n"),
        TarArchive.entry("jre/lib/modules", "modules-payload"),
    )

    private fun source(bytes: Long = 0, sha: String = ""): JreSource =
        JreSource(version = "test-1", url = "https://example.invalid/jre.tar.xz", expectedBytes = bytes, expectedSha256 = sha)

    private class FakeFetcher(private val entries: List<ByteArray>, private val failWith: IOException? = null) : JreFetcher {
        var calls = 0
            private set

        override fun fetch(url: String, destination: File, onBytes: (Long) -> Unit) {
            calls++
            if (failWith != null) throw failWith
            TarArchive.write(destination, entries)
            onBytes(destination.length())
        }
    }

    @Test
    fun installsAndUnpacksThePayload() {
        val installer = JreInstaller(filesDir, cacheDir, FakeFetcher(archiveEntries))
        val progress = mutableListOf<Int>()
        val result = installer.install(source()) { progress += it }

        assertTrue(result is JreInstallResult.Ready)
        val jreDir = (result as JreInstallResult.Ready).jreDir
        assertTrue(File(jreDir, "bin/java").isFile)
        assertEquals("modules-payload", File(jreDir, "lib/modules").readText())
        assertEquals("jre", jreDir.name)
        assertTrue(installer.isInstalled(source()))
        assertEquals(100, progress.last())
    }

    @Test
    fun secondInstallDoesNotDownloadAgain() {
        val fetcher = FakeFetcher(archiveEntries)
        val installer = JreInstaller(filesDir, cacheDir, fetcher)
        installer.install(source())
        val again = installer.install(source())

        assertEquals(1, fetcher.calls)
        assertTrue(again is JreInstallResult.Ready)
    }

    @Test
    fun wrongSizeIsReportedAsSizeMismatch() {
        val installer = JreInstaller(filesDir, cacheDir, FakeFetcher(archiveEntries))
        val result = installer.install(source(bytes = 1_234_567L))

        assertTrue(result is JreInstallResult.Failed)
        assertEquals(JreInstallError.SIZE_MISMATCH, (result as JreInstallResult.Failed).reason)
    }

    @Test
    fun wrongChecksumIsReportedSeparately() {
        val installer = JreInstaller(filesDir, cacheDir, FakeFetcher(archiveEntries))
        val result = installer.install(source(sha = "00".repeat(32)))

        assertTrue(result is JreInstallResult.Failed)
        assertEquals(JreInstallError.CHECKSUM_MISMATCH, (result as JreInstallResult.Failed).reason)
    }

    @Test
    fun payloadWithoutJreRootFailsExtraction() {
        // Real payload shape, but the top-level directory is payload/ instead of jre/.
        val entries = listOf(TarArchive.entry("payload/bin/java", "x"), TarArchive.entry("other/file", "y"))
        val installer = JreInstaller(filesDir, cacheDir, FakeFetcher(entries))
        val result = installer.install(source())

        assertTrue(result is JreInstallResult.Failed)
        assertEquals(JreInstallError.EXTRACT_FAILED, (result as JreInstallResult.Failed).reason)
        assertFalse(installer.isInstalled(source()))
    }

    @Test
    fun networkFailureIsReportedAsNetwork() {
        val installer = JreInstaller(filesDir, cacheDir, FakeFetcher(archiveEntries, IOException("connection reset")))
        val result = installer.install(source())

        assertTrue(result is JreInstallResult.Failed)
        assertEquals(JreInstallError.NETWORK, (result as JreInstallResult.Failed).reason)
    }

    @Test
    fun matchingSizeAndChecksumAreAccepted() {
        val download = File(cacheDir, "probe.tar.xz")
        TarArchive.write(download, archiveEntries)
        val sha = TarArchive.sha256(download)
        val size = download.length()

        val fetcher = FakeFetcher(archiveEntries)
        val installer = JreInstaller(Files.createTempDirectory("files2").toFile(), cacheDir, fetcher)
        val result = installer.install(source(bytes = size, sha = sha))

        assertTrue(result is JreInstallResult.Ready)
        assertEquals(1, fetcher.calls)
    }
}
