package com.v2ray.ang.ui.base

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Parent of every editor screen (Server*, SubEdit, RoutingEdit, UserAssetUrl…).
 *
 * Subclasses submit a save operation capturing its immutable command snapshot, or implement [doDelete]:
 * `null` means validation failed and the screen stays open (the subclass reports which field via
 * [toastError]); a [BaseResult] means success and the framework closes the screen with it.
 *
 * The success toast is shown by the caller from [BaseResult.notify], because the child's snackbar
 * host is already gone once it finishes.
 */
abstract class BaseEditViewModel<S : BaseUiState, A : BaseAction>(
    initialState: S,
) : BaseViewModel<S, A>(initialState) {

    private var mutationJob: Job? = null
    private val _isMutating = MutableStateFlow(false)

    /** True while a save or delete is running or its successful finish is awaiting delivery. */
    val isMutating: StateFlow<Boolean> = _isMutating.asStateFlow()

    /** Delete the edited entity. Returns `null` by default (screen has no delete action). */
    protected open suspend fun doDelete(): BaseResult? = null

    /** Capture the submitted snapshot in [block], never in a mutable pending-form property. */
    protected fun save(block: suspend () -> BaseResult?) = mutate(block)
    protected fun delete() = mutate { doDelete() }

    private fun mutate(block: suspend () -> BaseResult?) {
        if (_isMutating.value) return
        _isMutating.value = true
        mutationJob = launch {
            var awaitingFinish = false
            try {
                val result = block() ?: return@launch
                awaitingFinish = result.isOk
                finishWith(result)
            } finally {
                mutationJob = null
                if (!awaitingFinish) _isMutating.value = false
            }
        }
    }

    protected fun cancel() {
        if (!_isMutating.value) finishWith(BaseResult.Cancelled)
    }

    internal fun onMutationFinishHandled() {
        _isMutating.value = false
    }

    override fun onCleared() {
        mutationJob?.cancel()
        mutationJob = null
        _isMutating.value = false
        super.onCleared()
    }
}
