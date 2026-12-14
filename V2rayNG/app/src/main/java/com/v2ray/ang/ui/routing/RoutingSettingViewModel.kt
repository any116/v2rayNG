package com.v2ray.ang.ui.routing

import com.v2ray.ang.data.repository.RoutingRepository
import com.v2ray.ang.dto.routing.RoutingRuleRow
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class RoutingSettingViewModel @Inject constructor(
    private val repo: RoutingRepository
) : BaseViewModel<RoutingUiState, RoutingAction>(RoutingUiState()) {

    private var committedState: RoutingUiState? = null
    private val pendingUpdates = mutableListOf<RoutingUiState.() -> RoutingUiState>()
    private var operationJob: Job? = null
    private var exclusiveOperations = 0
    private var changed = false
    private var finishing = false

    init { load() }

    override fun onAction(action: RoutingAction) {
        if (finishing) return
        if (exclusiveOperations > 0 && action != RoutingAction.Back && action !is RoutingAction.ResultReceived) return
        when (action) {
            RoutingAction.Back -> finish()
            RoutingAction.AddRule -> open(AppRoute.RoutingEdit(ruleId = ""))
            is RoutingAction.EditRule -> if (state.isReady) open(AppRoute.RoutingEdit(ruleId = action.ruleId))
            is RoutingAction.ToggleRule -> toggle(action.ruleId, action.enabled)
            is RoutingAction.MoveRule -> move(action.fromId, action.toId)
            is RoutingAction.SelectDomainStrategy -> selectDomainStrategy(action.value)
            RoutingAction.PresetClicked -> platform(RoutingEvent.ShowDialog(RoutingDialog.Presets))
            is RoutingAction.PresetSelected -> handleImport(PendingImport.Preset(action.type))
            RoutingAction.ImportFromClipboard -> handleImport(PendingImport.Clipboard)
            RoutingAction.ImportFromQrCode -> open(AppRoute.Scanner)
            RoutingAction.ExportToClipboard -> export()
            is RoutingAction.ConfirmImport -> runExclusive { runImport(action.pending, onlyIfEmpty = false) }
            is RoutingAction.ResultReceived -> handleResult(action.result)
        }
    }

    private fun handleResult(result: BaseResult) {
        if (result is BaseResult.Selected) {
            result.values.firstOrNull()?.takeIf { it.isNotBlank() }
                ?.let { handleImport(PendingImport.Text(it)) }
        } else if (result.isOk) {
            changed = true
            load()
        }
    }

    private fun load() = runExclusive { reload() }

    private suspend fun reload() {
        committedState = null
        setState { copy(isReady = false) }
        val loaded = RoutingUiState(
            domainStrategy = repo.getDomainStrategy(),
            rules = repo.loadRuleRows(),
            isReady = true
        )
        committedState = loaded
        setState { loaded }
    }

    private fun enqueue(loading: Boolean = false, block: suspend () -> Unit) {
        val previous = operationJob
        operationJob = launch(loading = loading) {
            previous?.join()
            block()
        }
    }

    private fun runExclusive(block: suspend () -> Unit) {
        exclusiveOperations++
        enqueue(loading = true) {
            try {
                block()
            } finally {
                exclusiveOperations--
            }
        }
    }

    private fun persist(update: RoutingUiState.() -> RoutingUiState, write: suspend () -> Boolean) {
        pendingUpdates += update
        setState(update)
        enqueue {
            var saved = false
            try {
                saved = withContext(NonCancellable) { write() }
                if (saved) {
                    changed = true
                    committedState = requireNotNull(committedState).update()
                } else {
                    toastError()
                }
            } finally {
                pendingUpdates.remove(update)
                if (!saved) {
                    val restored = pendingUpdates.fold(requireNotNull(committedState)) { current, pending ->
                        current.pending()
                    }
                    setState { restored }
                }
            }
        }
    }

    private fun toggle(ruleId: String, enabled: Boolean) {
        if (!state.isReady || state.rules.none { it.id == ruleId && it.enabled != enabled }) return
        persist(update = { copy(rules = rules.map { if (it.id == ruleId) it.copy(enabled = enabled) else it }) }) {
            repo.setRuleEnabled(ruleId, enabled)
        }
    }

    private fun move(fromId: String, toId: String) {
        if (!state.isReady || fromId == toId) return
        val ids = state.rules.map(RoutingRuleRow::id).toMutableList()
        val from = ids.indexOf(fromId)
        val to = ids.indexOf(toId)
        if (from < 0 || to < 0) return
        ids.add(to, ids.removeAt(from))
        persist(update = {
            val byId = rules.associateBy(RoutingRuleRow::id)
            copy(rules = ids.map(byId::getValue))
        }) {
            repo.saveOrder(ids)
            true
        }
    }

    private fun selectDomainStrategy(value: String) {
        if (!state.isReady || value == state.domainStrategy) return
        persist(update = { copy(domainStrategy = value) }) {
            repo.setDomainStrategy(value)
            true
        }
    }

    private fun handleImport(pending: PendingImport) = runExclusive {
        if (committedState?.rules?.isEmpty() == true) {
            runImport(pending, onlyIfEmpty = true)
        } else if (!finishing) {
            platform(RoutingEvent.ShowDialog(RoutingDialog.ConfirmImport(pending)))
        }
    }

    private suspend fun runImport(pending: PendingImport, onlyIfEmpty: Boolean) {
        val imported = when (pending) {
            is PendingImport.Preset -> repo.importPresets(pending.type, onlyIfEmpty)
            PendingImport.Clipboard -> repo.importRulesets(repo.readClipboard(), onlyIfEmpty)
            is PendingImport.Text -> repo.importRulesets(pending.value, onlyIfEmpty)
        }
        if (!imported) {
            if (onlyIfEmpty) reload()
            toastError()
            return
        }
        changed = true
        reload()
        toastSuccess()
    }

    private fun export() = runExclusive {
        if (repo.exportToClipboard()) toastSuccess() else toastError()
    }

    private fun open(route: AppRoute) {
        if (operationJob?.isActive == true) {
            runExclusive { if (!finishing) navigate(route) }
        } else {
            navigate(route)
        }
    }

    private fun finish() {
        finishing = true
        launch {
            operationJob?.join()
            finishWith(
                if (changed) BaseResult.Changed(restartService = true, refreshList = false)
                else BaseResult.Cancelled
            )
        }
    }

    override fun onCleared() {
        operationJob?.cancel()
        operationJob = null
        super.onCleared()
    }
}
