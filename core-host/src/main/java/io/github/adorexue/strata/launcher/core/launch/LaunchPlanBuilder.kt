package io.github.adorexue.strata.launcher.core.launch

import io.github.adorexue.strata.launcher.core.game.ClasspathBuilder
import io.github.adorexue.strata.launcher.core.game.GameDirectory
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import java.io.File

/**
 * Turns a [LaunchConfig] plus what is actually on disk into a [LaunchPlan], or says why it cannot.
 *
 * Pure filesystem work: no coroutines, no Android, no native calls, so it is unit tested directly
 * against a temporary instance tree.
 */
object LaunchPlanBuilder {

    sealed interface Result {
        data class Ready(val plan: LaunchPlan) : Result

        data class Unavailable(val reason: String) : Result
    }

    fun build(
        config: LaunchConfig,
        gameDirectory: GameDirectory,
        nativeLibraryDir: String,
        runtimeJars: List<File> = emptyList(),
    ): Result {
        val normalized = config.normalized()
        if (!normalized.isValid()) return Result.Unavailable("launch config is incomplete")

        val instanceId = normalized.versionId
        if (!gameDirectory.clientJar(instanceId).isFile) {
            return Result.Unavailable("client jar missing for " + instanceId)
        }

        val manifest = gameDirectory.readManifest(instanceId)
            ?: return Result.Unavailable("version json missing for " + instanceId)
        val assetIndexId = manifest.assetIndexId
            ?: return Result.Unavailable("version json has no asset index for " + instanceId)

        val resolved = ClasspathBuilder.resolve(gameDirectory, instanceId, manifest, runtimeJars)
        if (resolved.entries.isEmpty()) return Result.Unavailable("class path is empty for " + instanceId)

        val gameDirPath = gameDirectory.root.absolutePath
        val descriptor = MinecraftLaunchArguments.offlineClient(
            config = normalized,
            gameDir = gameDirPath,
            assetsDir = gameDirectory.assetsDir.absolutePath,
            assetIndex = assetIndexId,
            nativeLibraryDir = nativeLibraryDir,
        ).let { vanilla ->
            // A Fabric/Forge instance ships its own entry point (KnotClient etc.); vanilla uses the default.
            vanilla.copy(mainClass = manifest.mainClass)
        }

        return Result.Ready(
            LaunchPlan(
                instanceId = instanceId,
                gameDir = gameDirPath,
                assetsDir = gameDirectory.assetsDir.absolutePath,
                assetIndexId = assetIndexId,
                classPath = resolved.classPath,
                descriptor = descriptor,
                notes = resolved.notes,
            ),
        )
    }
}
