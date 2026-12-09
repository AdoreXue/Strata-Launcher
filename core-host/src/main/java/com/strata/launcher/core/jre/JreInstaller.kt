package com.strata.launcher.core.jre

import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Installs the embedded-JRE payload that stratum_jvm_boot needs in a real directory.
 *
 * The APK does not carry the JRE (28 MB compressed would double the artifact and re-ship it on
 * every update), so the first launch has to produce one. Two ways in, in this order:
 *
 * 1. A JRE the user already put on the phone (/sdcard/Strata/jre-pack/<version>/). This is the
 *    offline path and it is tried first: a download that stalls for a minute looks exactly like a
 *    frozen launcher, which is what users report.
 * 2. The published .tar.xz, tried against every mirror in JreSource.altUrls before giving up.
 *
 * Either way the result is filesDir/jre/<version>/jre, because Android will not dlopen a
 * libjvm.so that lives on /sdcard (no exec, different mount flags); the copy is mandatory.
 *
 * Failure modes are told apart on purpose: a checksum failure and a full disk need different
 * messages in front of the user, and neither should look like a network problem.
 */
data class JreSource(
    val version: String,
    val url: String,
    val expectedBytes: Long,
    val expectedSha256: String,
    /** Mirrors tried after url fails; a slow link is the normal case on mobile networks. */
    val altUrls: List<String> = emptyList(),
)

sealed interface JreInstallResult {

    /** The JRE is on disk and complete; jreDir is the jre/ root to pass to the kernel. */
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
    /** Directories that may already hold <version>/ (a JRE root) or <version>/jre/ on disk. */
    private val localRoots: List<File> = DEFAULT_LOCAL_ROOTS,
    /** One line per decision, so a slow install can be explained afterwards. */
    private val log: (String) -> Unit = {},
) {

    /** Root of the extracted payload for source; the JRE itself is its jre/ child. */
    fun installRoot(source: JreSource): File = File(filesDir, "jre/" + source.version)

    fun jreDir(source: JreSource): File = File(installRoot(source), "jre")

    fun isInstalled(source: JreSource): Boolean {
        val root = installRoot(source)
        val marker = File(root, MARKER)
        if (!marker.isFile || !File(root, "jre/bin/java").exists()) return false
        return runCatching { marker.readText().trim() }.getOrNull() == markerLine(source)
    }

    /**
     * Makes source available locally. Safe to call repeatedly: an installed payload is reused
     * without touching the network. Blocking; call from a worker thread.
     *
     * @param onProgress 0..100, coarse milestones only.
     */
    fun install(source: JreSource, onProgress: (Int) -> Unit = {}): JreInstallResult {
        if (isInstalled(source)) {
            log("jre " + source.version + ": already installed at " + jreDir(source).absolutePath)
            onProgress(100)
            return JreInstallResult.Ready(jreDir(source))
        }

        val since = System.currentTimeMillis()
        val local = findLocalRoot(source)
        if (local != null) {
            log("jre " + source.version + ": importing the local JRE at " + local.absolutePath)
            onProgress(2)
            return importLocal(source, local, since, onProgress)
        }
        log("jre " + source.version + ": no local JRE under " + localRoots.joinToString(" ") { it.absolutePath })

        val required = source.expectedBytes * 3
        if (filesDir.usableSpace in 1 until required) {
            return JreInstallResult.Failed(
                JreInstallError.NOT_ENOUGH_SPACE,
                "need about " + (required / (1024 * 1024)) + " MiB, have " + (filesDir.usableSpace / (1024 * 1024)) + " MiB",
            )
        }

        val archive = File(cacheDir, "jre-" + source.version + ".tar.xz.part")
        try {
            onProgress(1)
            downloadOutcome(source, archive, onProgress)?.let { return it }
            onProgress(70)
            verify(source, archive)?.let { return it }
            onProgress(75)
            val root = installRoot(source)
            val staging = File(cacheDir, "jre-" + source.version + ".staging")
            staging.deleteRecursively()
            extractInto(archive, staging)?.let { return it }
            onProgress(95)
            if (root.exists()) root.deleteRecursively()
            root.parentFile?.mkdirs()
            if (!staging.renameTo(root)) {
                return fail(JreInstallError.IO, "cannot move the extracted JRE into place")
            }
            File(root, MARKER).writeText(markerLine(source) + "\n")
            log("jre " + source.version + ": downloaded and unpacked in " + (System.currentTimeMillis() - since) + " ms")
            onProgress(100)
            return JreInstallResult.Ready(jreDir(source))
        } finally {
            archive.delete()
            File(cacheDir, "jre-" + source.version + ".staging").deleteRecursively()
        }
    }

    /** First directory on disk that already holds a complete JRE for source. */
    private fun findLocalRoot(source: JreSource): File? {
        for (root in localRoots) {
            val candidates = listOf(File(root, source.version), File(File(root, source.version), "jre"), root)
            for (candidate in candidates) {
                if (looksLikeJre(candidate)) return candidate
            }
        }
        return null
    }

    /**
     * Copies a JRE found on disk into filesDir/jre/<version>/jre.
     *
     * The copy goes through a staging directory and one rename, so an interrupted copy can never
     * leave a half-populated JRE that still looks installed.
     */
    private fun importLocal(
        source: JreSource,
        local: File,
        since: Long,
        onProgress: (Int) -> Unit,
    ): JreInstallResult {
        val files = try {
            local.walkTopDown().filter { it.isFile }.toList()
        } catch (error: Exception) {
            return fail(JreInstallError.IO, "cannot read " + local.absolutePath + ": " + (error.message ?: ""))
        }
        if (files.isEmpty()) return fail(JreInstallError.IO, "local JRE at " + local.absolutePath + " is empty")

        val staging = File(cacheDir, "jre-" + source.version + ".local")
        val target = File(staging, "jre")
        try {
            staging.deleteRecursively()
            files.forEachIndexed { index, file ->
                val out = File(target, file.relativeTo(local).path)
                out.parentFile?.mkdirs()
                try {
                    file.copyTo(out, overwrite = true)
                } catch (error: IOException) {
                    return fail(JreInstallError.IO, "cannot copy " + file.absolutePath + ": " + (error.message ?: ""))
                }
                if (index % 128 == 0) onProgress(2 + (index * 91 / files.size))
            }
            if (!looksLikeJre(target)) {
                return fail(JreInstallError.EXTRACT_FAILED, "local JRE at " + local.absolutePath + " has no libjvm for " + source.version)
            }
            val root = installRoot(source)
            if (root.exists()) root.deleteRecursively()
            root.parentFile?.mkdirs()
            if (!staging.renameTo(root)) return fail(JreInstallError.IO, "cannot move the imported JRE into place")
            File(root, MARKER).writeText(markerLine(source) + "\n")
            log("jre " + source.version + ": imported " + files.size + " files from " + local.absolutePath + " in " + (System.currentTimeMillis() - since) + " ms")
            onProgress(100)
            return JreInstallResult.Ready(jreDir(source))
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    private fun downloadOutcome(source: JreSource, archive: File, onProgress: (Int) -> Unit): JreInstallResult.Failed? {
        archive.parentFile?.mkdirs()
        val urls = LinkedHashSet<String>()
        urls.add(source.url)
        urls.addAll(source.altUrls)
        var last: JreInstallResult.Failed? = null
        for (url in urls) {
            for (attempt in 1..ATTEMPTS_PER_URL) {
                try {
                    archive.delete()
                    fetcher.fetch(url, archive) { downloaded ->
                        if (source.expectedBytes > 0) {
                            val ratio = (downloaded * 68 / source.expectedBytes).coerceIn(0, 68)
                            onProgress(1 + ratio.toInt())
                        }
                    }
                    log("jre " + source.version + ": downloaded from " + url)
                    return null
                } catch (error: IOException) {
                    last = fail(JreInstallError.NETWORK, (error.message ?: "download failed") + " (" + url + ", attempt " + attempt + ")")
                    log("jre " + source.version + ": " + url + " attempt " + attempt + " failed: " + (error.message ?: ""))
                }
            }
        }
        return last ?: fail(JreInstallError.NETWORK, "no download url for " + source.version)
    }

    private fun verify(source: JreSource, archive: File): JreInstallResult.Failed? {
        if (!archive.isFile) return fail(JreInstallError.IO, "download produced no file")
        if (source.expectedBytes > 0 && archive.length() != source.expectedBytes) {
            return fail(
                JreInstallError.SIZE_MISMATCH,
                "expected " + source.expectedBytes + " bytes, got " + archive.length(),
            )
        }
        if (source.expectedSha256.isNotBlank()) {
            val actual = sha256(archive)
            if (!actual.equals(source.expectedSha256, ignoreCase = true)) {
                return fail(JreInstallError.CHECKSUM_MISMATCH, "sha256 " + actual)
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
        private const val ATTEMPTS_PER_URL = 2

        /** The one file stratum_jvm_boot will actually dlopen; its presence is the real test. */
        private val JVM_LIBRARIES = listOf("lib/server/libjvm.so", "lib/libjvm.so")

        /** An unpacked JRE always has one of these next to the VM. */
        private val JVM_ANCHORS = listOf("bin/java", "lib/modules")

        /** Where a user can drop a JRE by hand; first match wins. */
        val DEFAULT_LOCAL_ROOTS: List<File> = listOf(
            File("/storage/emulated/0/Strata/jre-pack"),
            File("/storage/emulated/0/Strata/runtime/jre"),
            File("/sdcard/Strata/jre-pack"),
            File("/sdcard/Strata/runtime/jre"),
        )

        internal fun looksLikeJre(dir: File): Boolean {
            if (!dir.isDirectory) return false
            if (JVM_LIBRARIES.none { File(dir, it).isFile }) return false
            return JVM_ANCHORS.any { File(dir, it).exists() }
        }

        /** What the kernel needs for Minecraft 1.20.1 on arm64. */
        val DEFAULT_SOURCE = JreSource(
            version = "jre21-arm64-20261205",
            url = "https://github.com/AdoreXue/android-openjdk-build-multiarch/releases/download/" +
                "jre21-latest/jre21-arm64-20261205-release.tar.xz",
            expectedBytes = 28_720_192L,
            expectedSha256 = "5a798aebb370237f46552b4925ccc452c62a87eb442d4f4cadea6918e5639db1",
            altUrls = listOf(
                "https://ghfast.top/https://github.com/AdoreXue/android-openjdk-build-multiarch/" +
                    "releases/download/jre21-latest/jre21-arm64-20261205-release.tar.xz",
                "https://gh-proxy.com/https://github.com/AdoreXue/android-openjdk-build-multiarch/" +
                    "releases/download/jre21-latest/jre21-arm64-20261205-release.tar.xz",
            ),
        )
    }
}

class HttpJreFetcher : JreFetcher {

    override fun fetch(url: String, destination: File, onBytes: (Long) -> Unit) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = "GET"
            }
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP " + code + " for " + url)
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

    private companion object {
        /** Short enough that a dead mirror is skipped while the user still waits on the screen. */
        const val TIMEOUT_MS = 20_000
    }
}
