package io.github.adorexue.strata.launcher.core.versions

import io.github.adorexue.strata.launcher.core.model.GameLoader
import io.github.adorexue.strata.launcher.core.model.GameVersion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Source of the instances shown on the home screen. */
interface VersionRepository {
    val versions: StateFlow<List<GameVersion>>

    suspend fun refresh()
}

/**
 * Static instance list. Version management (create/import/download) arrives with the Strata
 * download pipeline; until then the launcher shows representative rows.
 *
 * TODO(strata): replace with an on-disk instance store driven by the Strata runtime.
 */
class PlaceholderVersionRepository : VersionRepository {

    private val _versions = MutableStateFlow(createPlaceholderVersions(System.currentTimeMillis()))
    override val versions: StateFlow<List<GameVersion>> = _versions.asStateFlow()

    override suspend fun refresh() {
        _versions.value = _versions.value.toList()
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR

        /** "Last played" is rendered relatively, so the placeholder stamps are anchored to launch time. */
        fun createPlaceholderVersions(now: Long): List<GameVersion> = listOf(
            GameVersion(
                id = "1.21.4-fabric",
                displayName = "1.21.4 Fabric",
                minecraftVersion = "1.21.4",
                loader = GameLoader.FABRIC,
                lastPlayedAtMillis = now - 2 * HOUR,
                modCount = 42,
                isInstalled = true,
            ),
            GameVersion(
                id = "1.20.1-forge",
                displayName = "1.20.1 Forge",
                minecraftVersion = "1.20.1",
                loader = GameLoader.FORGE,
                lastPlayedAtMillis = now - 3 * DAY,
                modCount = 118,
                isInstalled = true,
            ),
            GameVersion(
                id = "1.21.4-vanilla",
                displayName = "1.21.4 原版",
                minecraftVersion = "1.21.4",
                loader = GameLoader.VANILLA,
                lastPlayedAtMillis = null,
                modCount = 0,
                isInstalled = true,
            ),
            GameVersion(
                id = "1.18.2-fabric",
                displayName = "1.18.2 Fabric",
                minecraftVersion = "1.18.2",
                loader = GameLoader.FABRIC,
                lastPlayedAtMillis = now - 21 * DAY,
                modCount = 7,
                isInstalled = false,
            ),
        )
    }
}
