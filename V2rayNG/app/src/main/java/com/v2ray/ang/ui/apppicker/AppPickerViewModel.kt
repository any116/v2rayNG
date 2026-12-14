package com.v2ray.ang.ui.apppicker

import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import androidx.savedstate.SavedState
import androidx.savedstate.read
import androidx.savedstate.savedState
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.repository.AppListRepository
import com.v2ray.ang.di.DefaultDispatcher
import com.v2ray.ang.dto.AppInfo
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@HiltViewModel
class AppPickerViewModel @Inject constructor(
    private val repo: AppListRepository,
    private val handle: SavedStateHandle,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher
) : BaseViewModel<AppPickerUiState, AppPickerAction>(initialState(handle)) {

    /** Unfiltered list; the state only ever exposes the filtered view of it. */
    private var allApps: List<AppInfo>? = null

    /**
     * Taken from the route before [restoreSavedState] runs, hence the entry state to diff the
     * result against. Declared above `init` on purpose: property initializers run first.
     */
    private val initialSelected: Set<String> = state.selected

    /** Held so a new keystroke cancels the pending filter instead of queueing another one. */
    private var queryJob: Job? = null

    init {
        restoreSavedState()
        handle.setSavedStateProvider(KEY_SAVED) {
            savedState { putStringList(KEY_SELECTED, state.selected.toList()) }
        }
        load()
    }

    override fun onAction(action: AppPickerAction) {
        when (action) {
            AppPickerAction.Back -> back()

            is AppPickerAction.ToggleApp -> toggle(action.packageName)

            AppPickerAction.SearchOpen -> setState { copy(searchActive = true) }
            AppPickerAction.SearchClose -> closeSearch()
            is AppPickerAction.QueryChanged -> requestFilter(action.filter, searchActive = true)

            is AppPickerAction.SelectAll -> mutateSelection(action.filter, repo::selectAll)
            is AppPickerAction.InvertSelection -> mutateSelection(action.filter, repo::invert)
        }
    }

    // ===== loading =====

    private fun load() = launch(loading = true) {
        allApps = repo.loadApps(selectedSnapshot = state.selected)
        refreshRows(debounce = false)?.join()
    }

    private fun restoreSavedState() {
        val selected = handle.get<SavedState>(KEY_SAVED)
            ?.read { getStringListOrNull(KEY_SELECTED) }?.toSet() ?: return
        setState { copy(selected = selected) }
    }

    // ===== search =====

    private fun requestFilter(filter: AppPickerFilter, searchActive: Boolean) {
        if (filter == state.filter) {
            setState { copy(searchActive = searchActive) }
            return
        }
        setState { copy(filter = filter, appliedFilter = null, searchActive = searchActive) }
        refreshRows(debounce = filter.query.isNotEmpty())
    }

    private fun closeSearch() = requestFilter(AppPickerFilter.Unfiltered, searchActive = false)

    private fun refreshRows(debounce: Boolean): Job? {
        queryJob?.cancel()
        val apps = allApps ?: return null
        val filter = state.filter
        return launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS.milliseconds)
            val rows = withContext(defaultDispatcher) {
                repo.filter(apps, filter.query, filter.unidentifiedAppName).map { it.toRow() }
            }
            currentCoroutineContext().ensureActive()
            setState { copy(apps = rows, appliedFilter = filter) }
        }.also { queryJob = it }
    }

    // ===== selection =====

    private fun toggle(packageName: String) {
        val current = state.selected
        val next = if (packageName in current) current - packageName else current + packageName
        setState { copy(selected = next) }
    }

    private fun mutateSelection(
        filter: AppPickerFilter,
        operation: (Set<String>, Collection<String>) -> Set<String>
    ) {
        val snapshot = state
        if (snapshot.bulkSelectionFilter != filter) return
        val visible = snapshot.apps.map { it.packageName }
        val next = operation(snapshot.selected, visible)
        setState { copy(selected = next) }
    }

    // ===== exit =====

    private fun back() {
        if (state.searchActive) {
            closeSearch()
            return
        }
        finishWith(
            if (state.selected == initialSelected) BaseResult.Cancelled
            else BaseResult.Selected(state.selected.sorted())
        )
    }

    // ===== reduction helpers =====

    private fun AppInfo.toRow() = AppRow(
        packageName = packageName,
        appName = appName,
        isUnidentified = packageName == AppConfig.UNIDENTIFIED_PACKAGE
    )

    override fun onCleared() {
        queryJob?.cancel()
        queryJob = null
        allApps = null
        super.onCleared()
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
        const val KEY_SAVED = "app_picker_saved_state"
        const val KEY_SELECTED = "selected"
    }
}

/**
 * Seeds the state from the route arguments.
 */
private fun initialState(handle: SavedStateHandle): AppPickerUiState {
    val route = handle.toRoute<AppRoute.AppPicker>()
    return AppPickerUiState(
        titleRes = route.titleRes.takeIf { it != 0 } ?: AppPickerUiState.DEFAULT_TITLE_RES,
        selected = route.selected.toSet()
    )
}
