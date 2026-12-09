package io.github.adorexue.strata.launcher.core.game

import io.github.adorexue.strata.launcher.core.json.Json
import io.github.adorexue.strata.launcher.core.json.JsonValue
import io.github.adorexue.strata.launcher.core.json.asArray
import io.github.adorexue.strata.launcher.core.json.asObject
import io.github.adorexue.strata.launcher.core.json.asString
import io.github.adorexue.strata.launcher.core.json.get

/**
 * The parts of a Minecraft version manifest (versions/<id>/<id>.json) the launcher actually needs:
 * which main class to run, which asset index to pass, and where its libraries live.
 *
 * Everything else in the manifest (arguments, rule blocks, natives extraction, checksums) belongs to
 * the runtime and the download side, not here.
 */
data class VersionManifest(
    val id: String,
    val mainClass: String,
    val assetIndexId: String?,
    val libraries: List<LibraryEntry>,
    val inheritsFrom: String?,
    val type: String?,
) {

    /** One entry of the manifest's library list. */
    data class LibraryEntry(
        /** Maven coordinates as written in the manifest, e.g. org.lwjgl:lwjgl:3.3.1. */
        val name: String,
        /** Jar path relative to the instance's libraries/ directory, or null when unresolvable. */
        val path: String?,
        /** True when the entry only carries natives classifiers (no plain artifact jar). */
        val isNative: Boolean,
    ) {
        val coordinates: String? get() = name.takeIf { it.isNotBlank() }
    }

    companion object {

        const val DEFAULT_MAIN_CLASS: String = "net.minecraft.client.main.Main"

        /**
         * Parses [jsonText]. Returns null when the document is not a JSON object; unknown or missing
         * fields fall back to sane defaults instead of failing, because manifests vary by version.
         */
        fun parse(jsonText: String, fallbackId: String): VersionManifest? {
            val fields = Json.parseOrNull(jsonText).asObject() ?: return null
            val id = fields["id"].asString()?.takeIf { it.isNotBlank() } ?: fallbackId
            val mainClass = fields["mainClass"].asString()?.takeIf { it.isNotBlank() } ?: DEFAULT_MAIN_CLASS
            val assetIndexId = fields["assetIndex"]?.get("id").asString()?.takeIf { it.isNotBlank() }
                ?: fields["assets"].asString()?.takeIf { it.isNotBlank() }
            val libraries = fields["libraries"].asArray().orEmpty().mapNotNull { element ->
                element.asObject()?.let { readLibrary(it) }
            }
            return VersionManifest(
                id = id,
                mainClass = mainClass,
                assetIndexId = assetIndexId,
                libraries = libraries,
                inheritsFrom = fields["inheritsFrom"].asString()?.takeIf { it.isNotBlank() },
                type = fields["type"].asString()?.takeIf { it.isNotBlank() },
            )
        }

        private fun readLibrary(entry: Map<String, JsonValue>): LibraryEntry? {
            val name = entry["name"].asString().orEmpty()
            val path = entry["downloads"]?.get("artifact")?.get("path").asString()?.takeIf { it.isNotBlank() }
                ?: mavenPath(name)
            val hasNatives = !entry["natives"].asObject().isNullOrEmpty()
            val classifierLooksNative = name.substringAfterLast(':').contains("natives", ignoreCase = true)
            if (name.isBlank() && path == null) return null
            return LibraryEntry(name = name, path = path, isNative = hasNatives || classifierLooksNative)
        }

        /** The jar file name Maven coordinates resolve to, e.g. lwjgl-glfw-3.3.1.jar. */
        fun artifactFileName(coordinates: String): String? {
            val parts = coordinates.split(':').filter { it.isNotBlank() }
            if (parts.size < 3) return null
            val classifier = parts.getOrNull(3)
            return parts[1] + "-" + parts[2] + (if (classifier != null) "-" + classifier else "") + ".jar"
        }

        /** Resolves Maven coordinates (group:artifact:version[:classifier]) to a libraries/ relative path. */
        fun mavenPath(coordinates: String): String? {
            val parts = coordinates.split(':').filter { it.isNotBlank() }
            if (parts.size < 3) return null
            val group = parts[0]
            val artifact = parts[1]
            val version = parts[2]
            val classifier = parts.getOrNull(3)
            val fileName = artifact + "-" + version + (if (classifier != null) "-" + classifier else "") + ".jar"
            return group.replace('.', '/') + "/" + artifact + "/" + version + "/" + fileName
        }
    }
}
