package io.github.adorexue.strata.launcher.core.game

import java.io.File

/**
 * Assembles the value of `-Djava.class.path` for one instance.
 *
 * Order matters: instance libraries first, then the client jar, then the runtime jars (LWJGL). A jar
 * that the manifest lists but that is not on disk can be covered by a runtime jar of the same file
 * name — that is how the six LWJGL modules ship, since they are not part of the instance tree.
 */
object ClasspathBuilder {

    /** A built classpath plus the decisions taken while building it, for the device log. */
    data class Result(val entries: List<File>, val notes: List<String>) {
        val classPath: String get() = entries.joinToString(File.pathSeparator) { it.absolutePath }
    }

    /**
     * Instance libraries, the client jar, then [runtimeJars].
     *
     * @param runtimeJars jars that come from the app rather than the instance (the LWJGL pack).
     */
    fun entries(gameDirectory: GameDirectory, instanceId: String, runtimeJars: List<File> = emptyList()): List<File> {
        val libraries = gameDirectory.libraryJars().sortedBy { it.absolutePath }
        val client = gameDirectory.clientJar(instanceId).takeIf { it.isFile }
        val runtime = runtimeJars.filter { it.isFile }.sortedBy { it.name.lowercase() }
        return (libraries + listOfNotNull(client) + runtime).distinctBy { it.absolutePath }
    }

    fun classpath(
        gameDirectory: GameDirectory,
        instanceId: String,
        runtimeJars: List<File> = emptyList(),
        separator: String = File.pathSeparator,
    ): String = join(entries(gameDirectory, instanceId, runtimeJars), separator)

    /**
     * Resolves the manifest's library list against what is on disk, substituting [runtimeJars] for
     * missing jars by file name and appending every runtime jar that nothing else covered.
     */
    fun resolve(
        gameDirectory: GameDirectory,
        instanceId: String,
        manifest: VersionManifest,
        runtimeJars: List<File>,
    ): Result {
        val notes = mutableListOf<String>()
        val runtimeByName = runtimeJars.filter { it.isFile }.associateBy { it.name.lowercase() }
        val ordered = mutableListOf<File>()

        fun add(file: File, origin: String) {
            if (ordered.any { it.absolutePath == file.absolutePath }) return
            ordered += file
            notes += origin
        }

        for (entry in manifest.libraries) {
            if (entry.isNative) continue
            val coordinates = entry.coordinates ?: continue
            val relative = entry.path ?: continue
            val local = File(gameDirectory.librariesDir, relative)
            if (local.isFile) {
                add(local, "instance " + coordinates)
                continue
            }
            val expected = VersionManifest.artifactFileName(coordinates)
            val substitute = expected?.let { runtimeByName[it.lowercase()] }
            if (substitute != null) {
                add(substitute, "runtime substitute for missing " + coordinates)
            } else {
                notes += "missing " + coordinates + " (no local jar, no runtime jar named " + (expected ?: "?") + ")"
            }
        }

        // Jars that sit in libraries/ but the manifest never mentioned (Forge fmlcore, authlib, ...).
        for (jar in gameDirectory.libraryJars().sortedBy { it.absolutePath }) {
            add(jar, "extra library " + jar.name)
        }

        val client = gameDirectory.clientJar(instanceId)
        if (client.isFile) add(client, "client jar")

        // The LWJGL modules must be present even if this manifest never listed them.
        for (jar in runtimeJars.filter { it.isFile }.sortedBy { it.name.lowercase() }) {
            add(jar, "runtime jar " + jar.name)
        }

        return Result(ordered, notes)
    }

    fun join(entries: List<File>, separator: String = File.pathSeparator): String =
        entries.joinToString(separator) { it.absolutePath }
}
