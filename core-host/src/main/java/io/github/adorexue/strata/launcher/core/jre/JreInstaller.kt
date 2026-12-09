package io.github.adorexue.strata.launcher.core.jre

import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Installs the embedded-JRE payload that `stratum_jvm_boot` needs in a real directory.
 *
 * The APK does not carry the JRE (28 MB compressed would double the artifact and re-ship it on
 * every update), so the first launch downloads it once into `filesDir/jre/<version>`. The archive
 * is a `.tar.xz` whose top-level directory is `jre/`; the extracted JRE root therefore ends up at
 * `filesDir/jre/<version>/jre` and that path is what the launcher passes as `jre_dir`.
 *
 * Failure modes are told apart on purpose: a checksum failure and a full disk need different
 * messages in front of the user, and neither should look like a network problem.
 */
data class JreSource(
    val version: String,
    val url: String,
    val expectedBytes: Long,
    val expectedSha256: String,
)

sealed interface JreInstallResult {

    /** The JRE is on disk and complete; [jreDir] is the `jre/` root to pass to the kernel. */
    data class Ready(val jreDir: File) : JreInstallResult

    data class Failed(val reason: JreInstallError, val detail: String) : JreInstallResult
}

enum class JreInstallError {
    NETWORK,
    SIZE_MISMATCH,
    CHECKSUM_MISMATCH,
    NOT_ENOUGH_SPACE,
    EXTRACT_FAILED,
    IO,
}

/** Downloads to a local file. Injectable so the installer can be tested without a network. */
fun interface JreFetcher {
    fun fetch(url: String, destination: File, onBytes: (Long) -> Unit)
}

class JreInstaller(
    private val filesDir: File,
    private val cacheDir: File,
    private val fetcher: JreFetcher = HttpJreFetcher(),
) {

    /** Root of the extracted payload for [source]; the JRE itself is its `jre/` child. */
    fun installRoot(source: JreSource): File = File(filesDir, "jre/${source.version}")

    fun jreDir(source: JreSource): File = File(installRoot(source), "jre")

    fun isInstalled(source: JreSource): Boolean {
        val root = installRoot(source)
        val marker = File(root, MARKER)
        if (!marker.isFile || !File(root, "jre/bin/java").exists()) return false
        return runCatching { marker.readText().trim() }.getOrNull() == markerLine(source)
    }

    /**
     * Makes [source] available locally. Safe to call repeatedly: an installed payload is reused
     * without touching the network. Blocking; call from a worker thread.
     *
     * @param onProgress 0..100, coarse milestones only.
     */
    fun install(source: JreSource, onProgress: (Int) -> Unit = {}): JreInstallResult {
        if (isInstalled(source)) {
            onProgress(100)
            return JreInstallResult.Ready(jreDir(source))
        }
        val required = source.expectedBytes * 3
        if (filesDir.usableSpace in 1 until required) {
            return JreInstallResult.Failed(
                JreInstallError.NOT_ENOUGH_SPACE,
                "need about ${required / (1024 * 1024)} MiB, have ${filesDir.usableSpace / (1024 * 1024)} MiB",
            )
        }

        val archive = File(cacheDir, "jre-${source.version}.tar.xz.part")
        try {
            onProgress(1)
            fetchOutcome(source, archive, onProgress)?.let { return it }
            onProgress(70)
            verify(source, archive)?.let { return it }
            onProgress(75)
            val root = installRoot(source)
            val staging = File(cacheDir, "jre-${source.version}.staging")
            staging.deleteRecursively()
            extractInto(archive, staging)?.let { return it }
            onProgress(95)
            if (root.exists()) root.deleteRecursively()
            root.parentFile?.mkdirs()
            if (!staging.renameTo(root)) {
                return fail(JreInstallError.IO, "cannot move the extracted JRE into place")
            }
            File(root, MARKER).writeText(markerLine(source) + "\n")
            onProgress(100)
            return JreInstallResult.Ready(jreDir(source))
        } finally {
            archive.delete()
            File(cacheDir, "jre-${source.version}.staging").deleteRecursively()
        }
    }

    private fun fetchOutcome(source: JreSource, archive: File, onProgress: (Int) -> Unit): JreInstallResult.Failed? {
        archive.parentFile?.mkdirs()
        archive.delete()
        return try {
            fetcher.fetch(source.url, archive) { downloaded ->
                if (source.expectedBytes > 0) {
                    val ratio = (downloaded * 68 / source.expectedBytes).coerceIn(0, 68)
                    onProgress(1 + ratio.toInt())
                }
            }
            null
        } catch (error: IOException) {
            fail(JreInstallError.NETWORK, error.message ?: "download failed")
        }
    }

    private fun verify(source: JreSource, archive: File): JreInstallResult.Failed? {
        if (!archive.isFile) return fail(JreInstallError.IO, "download produced no file")
        if (source.expectedBytes > 0 && archive.length() != source.expectedBytes) {
            return fail(
                JreInstallError.SIZE_MISMATCH,
                "expected ${source.expectedBytes} bytes, got ${archive.length()}",
            )
        }
        if (source.expectedSha256.isNotBlank()) {
            val actual = sha256(archive)
            if (!actual.equals(source.expectedSha256, ignoreCase = true)) {
                return fail(JreInstallError.CHECKSUM_MISMATCH, "sha256 $actual")
            }
        }
        return null
    }

    private fun extractInto(archive: File, staging: File): JreInstallResult.Failed? = try {
        archive.inputStream().use { raw ->
            XZInputStream(raw).use { tar ->
                TarExtractor.extract(tar, staging)
            }
        }
        if (!File(staging, "jre/bin/java").exists()) {
            fail(JreInstallError.EXTRACT_FAILED, "archive has no jre/bin/java")
        } else {
            null
        }
    } catch (error: Exception) {
        fail(JreInstallError.EXTRACT_FAILED, error.message ?: error.javaClass.simpleName)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun markerLine(source: JreSource): String =
        listOf(source.version, source.expectedBytes.toString(), source.expectedSha256.lowercase())
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    private fun fail(reason: JreInstallError, detail: String) = JreInstallResult.Failed(reason, detail)

    companion object {
        private const val MARKER = ".strata-jre"

        /** What the kernel needs for Minecraft 1.20.1 on arm64. */
        val DEFAULT_SOURCE = JreSource(
            version = "jre21-arm64-20261205",
            url = "https://github.com/AdoreXue/android-openjdk-build-multiarch/releases/download/" +
                "jre21-latest/jre21-arm64-20261205-release.tar.xz",
            expectedBytes = 28_720_192L,
            expectedSha256 = "5a798aebb370237f46552b4925ccc452c62a87eb442d4f4cadea6918e5639db1",
        )
    }
}

class HttpJreFetcher : JreFetcher {

    override fun fetch(url: String, destination: File, onBytes: (Long) -> Unit) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 30_000
                readTimeout = 30_000
                requestMethod = "GET"
            }
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code for $url")
            var total = 0L
            connection.inputStream.use { input ->
                destination.outputStream().use { out ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        total += read
                        onBytes(total)
                    }
                }
            }
        } finally {
            connection?.disconnect()
        }
    }
}
