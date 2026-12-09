package io.github.adorexue.strata.launcher.core.game

import io.github.adorexue.strata.launcher.core.model.GameLoader
import io.github.adorexue.strata.launcher.core.model.GameVersion
import java.util.Locale

/**
 * Turns what is physically on disk into the rows the home screen shows.
 *
 * Pure on purpose: no coroutines and no Android, so it is unit tested directly against a temp
 * directory tree.
 */
object GameScanner {

    fun scan(directory: GameDirectory): List<GameVersion> =
        directory.instanceIds().map { instanceId -> toGameVersion(directory, instanceId) }

    fun toGameVersion(directory: GameDirectory, instanceId: String): GameVersion {
        val manifest = directory.readManifest(instanceId)
        return GameVersion(
            id = instanceId,
            displayName = manifest?.id ?: instanceId,
            minecraftVersion = manifest?.inheritsFrom ?: manifest?.id ?: instanceId,
            loader = detectLoader(instanceId),
            lastPlayedAtMillis = null,
            modCount = directory.modJars(instanceId).size,
            isInstalled = directory.clientJar(instanceId).isFile,
        )
    }

    /** Loader is inferred from the instance id; a manifest that declares inheritsFrom is a modded build. */
    fun detectLoader(instanceId: String): GameLoader {
        val normalized = instanceId.lowercase(Locale.ROOT)
        return when {
            normalized.contains("fabric") -> GameLoader.FABRIC
            normalized.contains("forge") -> GameLoader.FORGE
            else -> GameLoader.VANILLA
        }
    }
}
