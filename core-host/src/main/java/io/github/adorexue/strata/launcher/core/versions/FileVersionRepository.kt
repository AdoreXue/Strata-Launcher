package io.github.adorexue.strata.launcher.core.versions

import io.github.adorexue.strata.launcher.core.game.GameDirectory
import io.github.adorexue.strata.launcher.core.game.GameScanner
import io.github.adorexue.strata.launcher.core.model.GameVersion
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * [VersionRepository] backed by a real instance directory. Scanning touches the filesystem, so it
 * runs on [ioDispatcher] and only when asked; the UI keeps showing the last known list meanwhile.
 */
class FileVersionRepository(
    private val directory: GameDirectory,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : VersionRepository {

    private val _versions = MutableStateFlow<List<GameVersion>>(emptyList())
    override val versions: StateFlow<List<GameVersion>> = _versions.asStateFlow()

    private val scanning = AtomicBoolean(false)

    override suspend fun refresh() {
        val scanned = withContext(ioDispatcher) {
            if (scanning.getAndSet(true)) return@withContext null
            try {
                GameScanner.scan(directory)
            } finally {
                scanning.set(false)
            }
        } ?: return
        _versions.value = scanned
    }
}
