package io.github.adorexue.strata.launcher.core.game

import java.io.File
import java.io.IOException

/**
 * Read-only view of a Minecraft instance root: the directory that holds versions/, libraries/ and
 * assets/. The launcher only inspects what the asset/download side placed there; it never writes
 * instance files itself.
 */
class GameDirectory(val root: File) {

    val exists: Boolean get() = root.isDirectory

    val versionsDir: File get() = File(root, "versions")
    val librariesDir: File get() = File(root, "libraries")
    val assetsDir: File get() = File(root, "assets")

    fun versionDir(instanceId: String): File = File(versionsDir, instanceId)

    fun versionJson(instanceId: String): File = File(versionDir(instanceId), instanceId + ".json")

    fun clientJar(instanceId: String): File = File(versionDir(instanceId), instanceId + ".jar")

    fun modsDir(instanceId: String): File = File(versionDir(instanceId), "mods")

    fun hasInstance(instanceId: String): Boolean =
        versionJson(instanceId).isFile || clientJar(instanceId).isFile

    /** Instance ids present on disk, newest first. Directories without json or client jar are skipped. */
    fun instanceIds(): List<String> {
        val directories = versionsDir.listFiles() ?: return emptyList()
        return directories.asSequence()
            .filter { it.isDirectory }
            .map { it.name }
            .filter { hasInstance(it) }
            .sortedWith(INSTANCE_ORDER)
            .toList()
    }

    fun readManifest(instanceId: String): VersionManifest? {
        val file = versionJson(instanceId)
        if (!file.isFile) return null
        return try {
            VersionManifest.parse(file.readText(), instanceId)
        } catch (error: IOException) {
            null
        }
    }

    fun modJars(instanceId: String): List<File> {
        val files = modsDir(instanceId).listFiles() ?: return emptyList()
        return files.asSequence()
            .filter { it.isFile && it.extension.equals("jar", ignoreCase = true) }
            .sortedBy { it.name }
            .toList()
    }

    /** Every jar under libraries/, in exactly one deterministic order. */
    fun libraryJars(): List<File> {
        if (!librariesDir.isDirectory) return emptyList()
        return librariesDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("jar", ignoreCase = true) }
            .sortedBy { it.path }
            .toList()
    }

    companion object {

        /** Where the asset/download side stages the Strata instance; overridable in settings later. */
        const val DEFAULT_ROOT_PATH: String = "/storage/emulated/0/Strata/.minecraft"

        fun default(): GameDirectory = GameDirectory(File(DEFAULT_ROOT_PATH))

        /**
         * Descending version order: numeric segments compare as numbers so 1.20.10 sorts above 1.20.9,
         * with a plain string comparison as tie-break. Loader suffixes only decide ties.
         */
        val INSTANCE_ORDER: Comparator<String> = Comparator { left, right -> compareInstances(left, right) }

        fun compareInstances(left: String, right: String): Int {
            val leftParts = segments(left)
            val rightParts = segments(right)
            for (index in 0 until minOf(leftParts.size, rightParts.size)) {
                val comparison = compareSegment(leftParts[index], rightParts[index])
                if (comparison != 0) return -comparison
            }
            val sizeComparison = rightParts.size.compareTo(leftParts.size)
            return if (sizeComparison != 0) sizeComparison else right.compareTo(left)
        }

        private fun segments(id: String): List<String> = id.split('.', '-', '_', '+')

        private fun compareSegment(left: String, right: String): Int {
            val leftNumber = left.toIntOrNull()
            val rightNumber = right.toIntOrNull()
            return when {
                leftNumber != null && rightNumber != null -> leftNumber.compareTo(rightNumber)
                leftNumber != null -> -1
                rightNumber != null -> 1
                else -> left.compareTo(right, ignoreCase = true)
            }
        }
    }
}
