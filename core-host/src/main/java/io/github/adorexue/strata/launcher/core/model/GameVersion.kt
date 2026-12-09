package io.github.adorexue.strata.launcher.core.model

/**
 * A launchable Minecraft Java instance as shown by the launcher home screen.
 *
 * This is a launcher-side projection only. The authoritative instance metadata lives on disk and
 * will be produced by the Strata runtime in a later milestone.
 */
data class GameVersion(
    val id: String,
    val displayName: String,
    val minecraftVersion: String,
    val loader: GameLoader,
    val lastPlayedAtMillis: Long?,
    val modCount: Int,
    val isInstalled: Boolean,
)

enum class GameLoader(val id: String) {
    VANILLA("vanilla"),
    FABRIC("fabric"),
    FORGE("forge");

    companion object {
        fun fromId(id: String?): GameLoader = entries.firstOrNull { it.id == id } ?: VANILLA
    }
}
