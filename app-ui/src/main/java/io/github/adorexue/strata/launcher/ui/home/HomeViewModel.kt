package io.github.adorexue.strata.launcher.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.adorexue.strata.launcher.core.versions.VersionRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Owns home state: the instance list, the selected instance and nothing else. All rendering
 * decisions live in the fragment; all business state lives here.
 */
class HomeViewModel(private val repository: VersionRepository) : ViewModel() {

    private val selectedVersionId = MutableStateFlow<String?>(null)
    private var refreshJob: Job? = null

    val uiState: StateFlow<HomeUiState> = combine(repository.versions, selectedVersionId) { versions, selectedId ->
        val effectiveId = selectedId ?: versions.firstOrNull()?.id
        HomeUiState(
            rows = versions.map { VersionRow(version = it, isSelected = it.id == effectiveId) },
            selected = versions.firstOrNull { it.id == effectiveId },
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = HomeUiState(),
    )

    fun select(versionId: String) {
        selectedVersionId.value = versionId
    }

    /** Re-reads instances from disk. Cheap and idempotent, so the fragment calls it on every start. */
    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch { repository.refresh() }
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        fun factory(repository: VersionRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { HomeViewModel(repository) }
        }
    }
}
