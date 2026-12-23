package com.v2ray.ang.ui.subscription

import com.v2ray.ang.R
import com.v2ray.ang.data.repository.SubRepository
import com.v2ray.ang.dto.subscription.SubUpdateOptions
import com.v2ray.ang.dto.subscription.SubscriptionUpdateResult
import com.v2ray.ang.extension.collection.moveItem
import com.v2ray.ang.util.Utils
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseText
import com.v2ray.ang.ui.base.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class SubSettingViewModel @Inject constructor(
    private val repo: SubRepository
) : BaseViewModel<SubUiState, SubAction>(
    SubUiState(confirmRemove = repo.confirmRemove())
) {

    private var persistedOptions = SubUpdateOptions()
    private var changed = false
    private var finishing = false
    private var writeJob: Job? = null
    private var updateJob: Job? = null

    private val _updateProgress = MutableStateFlow<SubUpdateProgress?>(null)
    val updateProgress: StateFlow<SubUpdateProgress?> = _updateProgress.asStateFlow()

    init {
        load()
    }

    override fun onAction(action: SubAction) {
        when (action) {
            SubAction.Back -> finish()
            SubAction.Add -> navigate(AppRoute.SubEdit())
            is SubAction.Edit -> edit(action.subId)
            is SubAction.RemoveConfirmed -> remove(action.subId)
            is SubAction.ToggleEnabled -> toggleEnabled(action.subId, action.enabled)
            is SubAction.Move -> move(action.fromId, action.toId)
            SubAction.UpdateSubscriptions -> updateSubscriptions()
            is SubAction.UpdateOne -> updateOneSubscription(action.subId)
            is SubAction.UpdateOptionsChanged -> setState { copy(updateOptions = action.options) }
            is SubAction.OpenUpdateOptions -> openUpdateOptions(action.subId)
            is SubAction.ConfirmUpdateOptions -> confirmUpdateOptions(action.subId)
            SubAction.DismissUpdateOptions -> setState { copy(updateOptions = persistedOptions) }
            is SubAction.ShareClicked -> platform(SubEvent.ShowShare(action.url))
            is SubAction.ShareMethodSelected -> share(action.method, action.url)
            is SubAction.ResultReceived -> if (action.result.isOk) {
                changed = true
                launch(loading = true) { reload() }
            }
        }
    }

    override fun onCleared() {
        writeJob?.cancel()
        writeJob = null
        super.onCleared()
    }

    // ===== Loading =====

    private fun load() = launch(loading = true) {
        persistedOptions = repo.loadUpdateOptions()
        setState { copy(updateOptions = persistedOptions) }
        reload()
    }

    private suspend fun reload() {
        awaitWrites()
        val rows = repo.loadSubscriptions().map { item ->
            SubRow(item.guid, item.remarks, item.url, Utils.formatTimestamp(item.lastUpdated), item.enabled)
        }
        setState { copy(subscriptions = rows) }
    }

    // ===== Serialised writes =====

    private fun enqueueWrite(block: suspend () -> Boolean): Job {
        val previous = writeJob
        val job = launch(onError = { toastError() }) {
            previous?.join()
            try {
                val saved = withContext(NonCancellable) { block() }
                if (saved) {
                    changed = true
                } else {
                    reloadSnapshot()
                    toastError()
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                reloadSnapshot()
                throw error
            }
        }
        writeJob = job
        return job
    }

    private suspend fun reloadSnapshot() {
        val rows = repo.loadSubscriptions().map { item ->
            SubRow(item.guid, item.remarks, item.url, Utils.formatTimestamp(item.lastUpdated), item.enabled)
        }
        setState { copy(subscriptions = rows) }
    }

    private suspend fun awaitWrites() {
        writeJob?.join()
    }

    // ===== Mutations =====

    private fun remove(subId: String) = launch(loading = true) {
        awaitWrites()
        repo.remove(subId)
        changed = true
        reload()
        toastSuccess()
    }

    private fun toggleEnabled(subId: String, enabled: Boolean) {
        val current = state.subscriptions.firstOrNull { it.guid == subId } ?: return
        if (current.enabled == enabled) return

        val updated = current.copy(enabled = enabled)
        setState {
            copy(subscriptions = subscriptions.map { if (it.guid == subId) updated else it })
        }
        enqueueWrite { repo.updateItem(subId, updated.enabled) }
    }

    private fun move(fromId: String, toId: String) {
        val rows = state.subscriptions.toMutableList()
        val from = rows.indexOfFirst { it.guid == fromId }
        val to = rows.indexOfFirst { it.guid == toId }
        if (!rows.moveItem(from, to)) return
        setState { copy(subscriptions = rows) }

        val guids = rows.map { it.guid }
        enqueueWrite {
            repo.saveOrder(guids)
            true
        }
    }

    private fun edit(subId: String) = launch {
        awaitWrites()
        navigate(AppRoute.SubEdit(subId))
    }

    // ===== Update =====

    private fun openUpdateOptions(subId: String?) {
        val subscription = subId?.let { id ->
            state.subscriptions.firstOrNull { it.guid == id && it.hasUrl } ?: return
        }
        setState { copy(updateOptions = persistedOptions) }
        platform(SubEvent.ShowUpdateOptions(subscription))
    }

    private suspend fun updateOne(subId: String, options: SubUpdateOptions) {
        awaitWrites()
        if (state.subscriptions.none { it.guid == subId }) return

        if (options.autoTestAfterUpdate) {
            if (repo.updateInBackground(subIds = listOf(subId), forced = true)) {
                changed = true
                toast(R.string.subscription_updater_job_tips)
            } else {
                toastError()
            }
            return
        }

        _updateProgress.value = SubUpdateProgress(0, 1)
        val result = try {
            repo.updateOne(subId)
        } finally {
            _updateProgress.value = null
        }

        reportUpdateResult(result, single = true)
        changed = true
        reload()
    }

    private fun updateOneSubscription(subId: String) {
        if (updateJob?.isActive == true) return
        updateJob = launch(loading = true) {
            updateOne(subId, SubUpdateOptions(updateSubscription = true))
        }
    }

    private fun updateSubscriptions() {
        if (updateJob?.isActive == true) return
        updateJob = launch(loading = true) {
            updateAll(SubUpdateOptions(updateSubscription = true))
        }
    }

    private fun confirmUpdateOptions(subId: String?) {
        if (updateJob?.isActive == true) return
        val options = state.updateOptions
        updateJob = launch(loading = true) {
            withContext(NonCancellable) { repo.saveUpdateOptions(options) }
            persistedOptions = options
            platform(SubEvent.CloseUpdateOptions)
            if (subId == null) updateAll(options) else updateOne(subId, options)
        }
    }

    private suspend fun updateAll(options: SubUpdateOptions) {
        awaitWrites()
        if (!options.updateSubscription) {
            toastInfo(R.string.title_sub_update)
            return
        }

        if (options.autoTestAfterUpdate) {
            if (repo.updateInBackground()) {
                changed = true
                toast(R.string.subscription_updater_job_tips)
            } else {
                toastError()
            }
            return
        }

        val result = try {
            repo.updateAll { done, total -> _updateProgress.value = SubUpdateProgress(done, total) }
        } finally {
            _updateProgress.value = null
        }

        reportUpdateResult(result, single = false)
        changed = true
        reload()
    }

    private fun reportUpdateResult(result: SubscriptionUpdateResult, single: Boolean) {
        val total = result.successCount + result.failureCount + result.skipCount
        when {
            total == 0 && !single -> toast(R.string.title_update_subscription_no_subscription)
            result.successCount > 0 && result.failureCount + result.skipCount == 0 ->
                toast(BaseText.of(R.string.title_update_config_count, result.configCount))
            else -> toast(
                BaseText.of(
                    R.string.title_update_subscription_result,
                    result.configCount,
                    result.successCount,
                    result.failureCount,
                    result.skipCount
                )
            )
        }
    }

    // ===== Share =====

    private fun share(method: ShareMethod, url: String) {
        when (method) {
            ShareMethod.QR_CODE -> launch(loading = true) {
                val bitmap = repo.createQrCode(url)
                if (bitmap == null) toastError()
                else platform(SubEvent.ShowQrCode(bitmap))
            }
            ShareMethod.CLIPBOARD -> launch {
                if (repo.copyToClipboard(url)) toastSuccess() else toastError()
            }
        }
    }

    // ===== Finishing =====

    private fun finish() {
        if (finishing) return
        finishing = true
        launch {
            awaitWrites()
            finishWith(
                if (changed) BaseResult.Changed(refreshList = true) else BaseResult.Cancelled
            )
        }
    }
}
