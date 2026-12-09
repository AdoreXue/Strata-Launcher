package io.github.adorexue.strata.launcher.core.game

import io.github.adorexue.strata.launcher.core.json.Json
import io.github.adorexue.strata.launcher.core.json.JsonValue
import io.github.adorexue.strata.launcher.core.json.asArray
import io.github.adorexue.strata.launcher.core.json.asObject
import io.github.adorexue.strata.launcher.core.json.asString
import io.github.adorexue.strata.launcher.core.json.get
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * The LWJGL payload the launcher adds on top of an instance: the six Java modules plus the Android
 * arm64 native libraries.
 *
 * The natives deliberately exclude GLFW and GL: those come from the Strata runtime, because the
 * kernel owns the window and the GL context, and a second GLFW build would fight it.
 */
data class LwjglPack(
    /** Directory the archive was extracted to. */
    val root: File,
    /** The module jars, sorted by name. */
    val jars: List<File>,
    /** Native libraries to place next to the kernel's own .so files. */
    val natives: List<File>,
    /** Version from the archive's MANIFEST.json, or null when it carried none. */
    val version: String?,
) {
    val isUsable: Boolean get() = jars.isNotEmpty()
}

sealed interface LwjglInstallResult {
    data class Ready(val pack: LwjglPack) : LwjglInstallResult

    data class Failed(val reason: String) : LwjglInstallResult
}

/**
 * Extracts `strata-lwjgl-pack.zip` and checks it against its own MANIFEST.json.
 *
 * The layout is discovered rather than assumed: the archive's nesting is the pack team's business,
 * all this needs is the jar list and the native list. Sizes and hashes are verified when the
 * manifest lists them, so a truncated download cannot reach the JVM.
 */
object LwjglPackInstaller {

    const val MARKER: String = ".strata-lwjgl"
    const val MANIFEST_NAME: String = "MANIFEST.json"

    fun install(archive: File, destination: File): LwjglInstallResult {
        if (!archive.isFile) return LwjglInstallResult.Failed("archive missing: " + archive.path)
        val staging = File(destination.parentFile ?: destination, destination.name + ".staging")
        staging.deleteRecursively()
        if (!staging.mkdirs()) return LwjglInstallResult.Failed("cannot create " + staging.path)
        return try {
            val count = unzip(archive, staging)
            if (count == 0) return LwjglInstallResult.Failed("archive is empty")
            val manifest = findManifest(staging)
            val problem = manifest?.let { verify(it, readManifestFields(it)) }
            if (problem != null) return LwjglInstallResult.Failed(problem)

            val version = manifest?.let { readManifestFields(it)["lwjglVersion"].asString() }
            val staged = read(staging, version)
            if (!staged.isUsable) return LwjglInstallResult.Failed("archive has no LWJGL jars")
            if (staged.natives.isEmpty()) return LwjglInstallResult.Failed("archive has no native libraries")

            destination.deleteRecursively()
            destination.parentFile?.mkdirs()
            if (!staging.renameTo(destination)) {
                return LwjglInstallResult.Failed("cannot move the pack into place")
            }
            File(destination, MARKER).writeText((version ?: "") + "\n")
            LwjglInstallResult.Ready(read(destination, version))
        } catch (error: IOException) {
            LwjglInstallResult.Failed(error.message ?: error.javaClass.simpleName)
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Reads an already extracted pack; empty lists when [root] holds nothing. */
    fun read(root: File, version: String? = null): LwjglPack {
        val marker = File(root, MARKER)
        val recorded = if (marker.isFile) marker.readText().trim().takeIf { it.isNotEmpty() } else null
        val jars = root.walkTopDown()
            .filter { it.isFile && it.extension.equals("jar", ignoreCase = true) }
            .sortedBy { it.name.lowercase() }
            .toList()
        val natives = root.walkTopDown()
            .filter { it.isFile && it.extension.equals("so", ignoreCase = true) }
            .sortedBy { it.name.lowercase() }
            .toList()
        return LwjglPack(root = root, jars = jars, natives = natives, version = version ?: recorded)
    }

    private fun unzip(archive: File, staging: File): Int {
        var count = 0
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (name.endsWith("/")) {
                    zip.closeEntry()
                    continue
                }
                if (name.startsWith("/") || name.split('/').any { it == ".." }) {
                    throw IOException("pack entry escapes the target directory: " + name)
                }
                val target = File(staging, name)
                target.parentFile?.mkdirs()
                target.outputStream().use { out -> zip.copyTo(out) }
                zip.closeEntry()
                count++
            }
        }
        return count
    }

    private fun findManifest(staging: File): File? =
        staging.walkTopDown().firstOrNull { it.isFile && it.name == MANIFEST_NAME }

    private fun readManifestFields(manifest: File): Map<String, JsonValue> {
        val parsed = Json.parseOrNull(manifest.readText())
        return parsed.asObject() ?: emptyMap()
    }

    /** @return a human readable failure, or null when every listed file matches. */
    private fun verify(manifest: File, fields: Map<String, JsonValue>): String? {
        val files = fields["files"].asArray().orEmpty()
        if (files.isEmpty()) return null
        val manifestDir = manifest.parentFile ?: return null
        val candidates = listOfNotNull(
            manifestDir,
            manifestDir.parentFile,
            manifestDir.parentFile?.parentFile,
            manifestDir.parentFile?.parentFile?.parentFile,
        )
        for (element in files) {
            val entry = element.asObject() ?: continue
            val path = entry["path"].asString()?.takeIf { it.isNotBlank() } ?: continue
            val file = candidates.firstNotNullOfOrNull { dir -> File(dir, path).takeIf { it.isFile } }
                ?: return "pack is missing " + path
            val expectedSize = (entry["size"] as? JsonValue.Num)?.value?.toLong()
            if (expectedSize != null && file.length() != expectedSize) {
                return "size mismatch for " + path + ": expected " + expectedSize + ", got " + file.length()
            }
            val expectedSha = entry["sha256"].asString()
            if (!expectedSha.isNullOrBlank() && !sha256(file).equals(expectedSha, ignoreCase = true)) {
                return "sha256 mismatch for " + path
            }
        }
        return null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }
}
