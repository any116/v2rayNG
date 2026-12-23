package com.v2ray.ang.ui.perappproxy

import com.v2ray.ang.R
import com.v2ray.ang.data.repository.perappproxy.PerAppProxyPreferences
import com.v2ray.ang.data.repository.perappproxy.PerAppProxyRepository
import com.v2ray.ang.dto.AppInfo
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

private const val SEARCH_DEBOUNCE_MS = 300L

@HiltViewModel
class PerAppProxyViewModel @Inject constructor(
    private val repo: PerAppProxyRepository
) : BaseViewModel<PerAppProxyUiState, PerAppProxyAction>(initialState(repo)) {

    private var allApps: List<AppInfo>? = null
    private var queryJob: Job? = null
    private var selectionJob: Job? = null
    private var persistJob: Job? = null
    private var persistRevision = 0L
    private val initialPreferences = state.preferences()
    private var savedPreferences = initialPreferences

    init {
        load()
    }

    override fun onAction(action: PerAppProxyAction) {
        if (state.isClosing) return
        when (action) {
            PerAppProxyAction.Back -> finish()
            is PerAppProxyAction.ToggleApp -> editSelection { toggled(action.packageName) }
            is PerAppProxyAction.PerAppProxyChanged -> changeRoutingSwitch { copy(perAppProxyEnabled = action.enabled) }
            is PerAppProxyAction.BypassModeChanged -> changeRoutingSwitch { copy(bypassMode = action.enabled) }
            PerAppProxyAction.SearchOpen -> setState { copy(searchActive = true) }
            PerAppProxyAction.SearchClose -> applyQuery("", searchActive = false, debounce = false)
            is PerAppProxyAction.QueryChanged -> changeQuery(action.value)
            PerAppProxyAction.SelectAll -> mutateVisible(repo::toggleAll)
            PerAppProxyAction.InvertSelection -> mutateVisible(repo::invert)
            PerAppProxyAction.SelectRecommended -> selectRecommended()
            PerAppProxyAction.ImportSelection -> importSelection()
            PerAppProxyAction.ExportSelection -> exportSelection()
        }
    }

    private fun load() = launch(loading = true) {
        allApps = repo.loadApps(selectedSnapshot = state.selected)
        filterRows(state.query, debounce = false)
    }

    private fun changeQuery(query: String) {
        if (query == state.query) return
        applyQuery(query, searchActive = true, debounce = query.isNotEmpty())
    }

    private fun applyQuery(query: String, searchActive: Boolean, debounce: Boolean) {
        setState { copy(query = query, searchActive = searchActive) }
        filterRows(query, debounce)
    }

    private fun filterRows(query: String, debounce: Boolean) {
        queryJob?.cancel()
        val apps = allApps ?: return
        if (query == state.appliedQuery) return
        queryJob = launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS.milliseconds)
            val rows = withContext(Dispatchers.Default) {
                repo.filter(apps, query).map { ProxyAppRow(packageName = it.packageName, appName = it.appName) }
            }
            currentCoroutineContext().ensureActive()
            setState { copy(apps = rows, appliedQuery = query) }
        }
    }

    private fun toggled(packageName: String): Set<String> = with(state.selected) {
        if (packageName in this) this - packageName else this + packageName
    }

    private fun editSelection(change: (Set<String>) -> Set<String>) {
        selectionJob?.cancel()
        val current = state.preferences()
        val selected = change(current.selected)
        if (selected == current.selected) return
        updateSelection(selected)
    }

    private fun mutateVisible(operation: (Set<String>, Collection<String>) -> Set<String>) {
        if (!state.canMutateVisible) return
        selectionJob?.cancel()
        val visible = state.apps.map { it.packageName }
        updateSelection(operation(state.selected, visible), enableRouting = true)
    }

    private fun selectRecommended() = replaceSelection {
        val installed = installedPackages() ?: return@replaceSelection
        val recommended = repo.fetchRecommendedList()
        currentCoroutineContext().ensureActive()
        val selection = repo.recommendedSelection(installed, recommended, state.bypassMode)
        if (selection == null) {
            toastError()
            return@replaceSelection
        }
        updateSelection(selection, enableRouting = true, notify = true)
    }

    private fun importSelection() = replaceSelection {
        val content = repo.readClipboard()
        currentCoroutineContext().ensureActive()
        if (content.isBlank()) {
            toastError(R.string.toast_none_data_clipboard)
            return@replaceSelection
        }
        val installed = installedPackages() ?: return@replaceSelection
        val selection = repo.importSelection(content, installed, state.bypassMode)
        currentCoroutineContext().ensureActive()
        if (selection == null) {
            toastError(R.string.toast_decoding_failed)
            return@replaceSelection
        }
        updateSelection(
            selection.selected,
            enableRouting = true,
            bypassMode = selection.bypassMode,
            notify = true
        )
    }

    private fun replaceSelection(block: suspend () -> Unit) {
        selectionJob?.cancel()
        selectionJob = launch(loading = true) { block() }
    }

    private fun installedPackages(): Set<String>? {
        val apps = allApps
        if (apps.isNullOrEmpty()) {
            toastError(R.string.toast_none_data)
            return null
        }
        return apps.mapTo(mutableSetOf()) { it.packageName }
    }

    private fun exportSelection() = launch {
        val selection = state.selected
        if (selection.isEmpty()) {
            toastError(R.string.toast_none_data)
            return@launch
        }
        if (repo.exportSelection(state.bypassMode, selection)) toastSuccess() else toastError()
    }

    private fun changeRoutingSwitch(change: PerAppProxyPreferences.() -> PerAppProxyPreferences) {
        selectionJob?.cancel()
        val revision = ++persistRevision
        val previous = persistJob
        persistJob = launch(onError = {
            if (revision == persistRevision) restorePersistedPreferences()
            if (!state.isClosing) toastError()
        }) {
            previous?.join()
            val current = state.preferences()
            val next = current.change()
            if (next == current) return@launch
            savePreferences(next)
            setState {
                copy(
                    perAppProxyEnabled = next.perAppProxyEnabled,
                    bypassMode = next.bypassMode
                )
            }
        }
    }

    private fun updateSelection(
        selected: Set<String>,
        enableRouting: Boolean = false,
        bypassMode: Boolean? = null,
        notify: Boolean = false
    ) {
        val current = state.preferences()
        val unchanged = selected == current.selected &&
            (!enableRouting || current.perAppProxyEnabled) &&
            (bypassMode == null || bypassMode == current.bypassMode)
        if (unchanged && !notify) return
        setState { copy(selected = selected) }
        val revision = ++persistRevision
        val previous = persistJob
        persistJob = launch(loading = notify, onError = {
            if (revision == persistRevision) restorePersistedPreferences()
            if (!state.isClosing) toastError()
        }) {
            previous?.join()
            val latest = state.preferences()
            val target = latest.copy(
                perAppProxyEnabled = if (enableRouting) true else latest.perAppProxyEnabled,
                bypassMode = bypassMode ?: latest.bypassMode
            )
            savePreferences(target)
            setState {
                copy(
                    perAppProxyEnabled = target.perAppProxyEnabled,
                    bypassMode = target.bypassMode
                )
            }
            if (notify && !state.isClosing) toastSuccess()
        }
    }

    private fun restorePersistedPreferences() {
        setState {
            copy(
                selected = savedPreferences.selected,
                perAppProxyEnabled = savedPreferences.perAppProxyEnabled,
                bypassMode = savedPreferences.bypassMode
            )
        }
    }

    private suspend fun savePreferences(next: PerAppProxyPreferences) {
        if (next == savedPreferences) return
        withContext(NonCancellable) {
            repo.savePreferences(next)
            savedPreferences = next
        }
    }

    private fun finish() {
        setState { copy(isClosing = true) }
        selectionJob?.cancel()
        launch(loading = true, onError = {
            restorePersistedPreferences()
            setState { copy(isClosing = false) }
            toastError()
        }) {
            persistJob?.join()
            savePreferences(state.preferences())
            val result = if (savedPreferences != initialPreferences) {
                BaseResult.Changed(restartService = true, refreshList = false)
            } else {
                BaseResult.Cancelled
            }
            finishWith(result)
        }
    }

    override fun onCleared() {
        queryJob?.cancel()
        selectionJob?.cancel()
        super.onCleared()
    }
}

private fun PerAppProxyUiState.preferences() = PerAppProxyPreferences(selected, perAppProxyEnabled, bypassMode)

private fun initialState(repo: PerAppProxyRepository): PerAppProxyUiState {
    val prefs = repo.loadPreferences()
    return PerAppProxyUiState(
        selected = prefs.selected,
        perAppProxyEnabled = prefs.perAppProxyEnabled,
        bypassMode = prefs.bypassMode
    )
}
