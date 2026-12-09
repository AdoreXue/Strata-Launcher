package io.github.adorexue.strata.launcher.core.game

import android.content.res.AssetManager
import io.github.adorexue.strata.launcher.core.json.Json
import io.github.adorexue.strata.launcher.core.json.JsonValue
import io.github.adorexue.strata.launcher.core.json.asArray
import io.github.adorexue.strata.launcher.core.json.asObject
import io.github.adorexue.strata.launcher.core.json.asString
import io.github.adorexue.strata.launcher.core.json.get
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Where the LWJGL module jars come from at runtime.
 *
 * They ship inside the APK (CI copies them out of \`strata-lwjgl-3.3.1-arm64-v8a.zip\`), because the JVM
 * needs real file paths on its class path and cannot read assets. The native libraries are **not**
 * here: those land in \`jniLibs\`, which Android extracts into \`nativeLibraryDir\`.
 */
interface LwjglAssetSource {
    /** Jar file names directly under \`assets/lwjgl/jars\`, stable order. */
    fun jarNames(): List<String>

    fun openJar(name: String): InputStream

    /** The pack's \`MANIFEST.json\` text when the build shipped one, for size/hash checks. */
    fun manifestJson(): String? = null
}

/** Production [LwjglAssetSource] over \`app-ui/src/main/assets\`. */
class AssetManagerLwjglAssetSource(
    private val assets: AssetManager,
    private val assetDir: String = LwjglAssetInstaller.ASSET_DIR,
    private val manifestAsset: String = LwjglAssetInstaller.MANIFEST_ASSET,
) : LwjglAssetSource {

    override fun jarNames(): List<String> = runCatching {
        assets.list(assetDir).orEmpty()
            .filter { it.endsWith(".jar", ignoreCase = true) }
            .sortedBy { it.lowercase() }
    }.getOrDefault(emptyList())

    override fun openJar(name: String): InputStream = assets.open("$assetDir/$name")

    override fun manifestJson(): String? = runCatching {
        assets.open(manifestAsset).bufferedReader().use { it.readText() }
    }.getOrNull()
}

/**
 * Copies the bundled jars out of the APK into the app's files directory once, so the kernel receives
 * the same real paths on every boot.
 *
 * A marker holding the jar listing makes the second and later launches a directory read. When the
 * build shipped a \`MANIFEST.json\`, every copied jar is checked against its recorded size and sha256.
 */
object LwjglAssetInstaller {

    const val ASSET_DIR: String = "lwjgl/jars"
    const val MANIFEST_ASSET: String = "lwjgl/MANIFEST.json"
    const val MARKER: String = ".strata-jars"

    fun install(source: LwjglAssetSource, destination: File): LwjglInstallResult {
        val names = source.jarNames()
        if (names.isEmpty()) {
            return LwjglInstallResult.Failed("app assets carry no LWJGL jars under " + ASSET_DIR)
        }
        val signature = names.joinToString("\n")
        val marker = File(destination, MARKER)
        if (marker.isFile && marker.readText() == signature) {
            val existing = names.map { File(destination, it) }
            if (existing.all { it.isFile }) {
                return LwjglInstallResult.Ready(LwjglPack(destination, existing, emptyList(), null))
            }
        }

        destination.deleteRecursively()
        if (!destination.mkdirs()) {
            return LwjglInstallResult.Failed("cannot create " + destination.path)
        }
        val expected = expectedFiles(source.manifestJson())
        for (name in names) {
            val target = File(destination, name)
            try {
                source.openJar(name).use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            } catch (error: IOException) {
                destination.deleteRecursively()
                return LwjglInstallResult.Failed("cannot copy " + name + ": " + (error.message ?: "IO error"))
            }
            val check = expected[target.name] ?: continue
            if (check.size != null && target.length() != check.size) {
                destination.deleteRecursively()
                return LwjglInstallResult.Failed("size mismatch for " + name + ": expected " + check.size + ", got " + target.length())
            }
            if (!check.sha256.isNullOrBlank() && !sha256(target).equals(check.sha256, ignoreCase = true)) {
                destination.deleteRecursively()
                return LwjglInstallResult.Failed("sha256 mismatch for " + name)
            }
        }
        marker.writeText(signature)
        return LwjglInstallResult.Ready(LwjglPack(destination, names.map { File(destination, it) }, emptyList(), null))
    }

    private class Expected(val size: Long?, val sha256: String?)

    private fun expectedFiles(manifestJson: String?): Map<String, Expected> {
        if (manifestJson.isNullOrBlank()) return emptyMap()
        val fields = Json.parseOrNull(manifestJson).asObject() ?: return emptyMap()
        val result = LinkedHashMap<String, Expected>()
        for (element in fields["files"].asArray().orEmpty()) {
            val entry = element.asObject() ?: continue
            val path = entry["path"].asString()?.takeIf { it.isNotBlank() } ?: continue
            val name = path.substringAfterLast('/')
            val size = (entry["size"] as? JsonValue.Num)?.value?.toLong()
            result[name] = Expected(size, entry["sha256"].asString())
        }
        return result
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
