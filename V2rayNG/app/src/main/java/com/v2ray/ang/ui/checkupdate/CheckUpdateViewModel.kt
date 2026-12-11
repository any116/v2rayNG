package com.v2ray.ang.ui.checkupdate

import com.v2ray.ang.R
import com.v2ray.ang.data.repository.CheckUpdateRepository
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import javax.inject.Inject

@HiltViewModel
class CheckUpdateViewModel @Inject constructor(
    private val repo: CheckUpdateRepository
) : BaseViewModel<CheckUpdateUiState, CheckUpdateAction>(CheckUpdateUiState()) {

    private var checkJob: Job? = null
    private var preReleaseWrite: Job? = null
    private var autoCheckWrite: Job? = null

    init {
        setState {
            copy(
                checkPreRelease = repo.isCheckPreRelease(),
                autoCheck = repo.isAutoCheckEnabled(),
                versionText = repo.appVersionText()
            )
        }
        launch(onError = {}) {
            val text = repo.fullVersionText()
            setState { copy(versionText = text) }
        }
    }

    override fun onAction(action: CheckUpdateAction) {
        when (action) {
            CheckUpdateAction.Back -> finishWith()
            is CheckUpdateAction.TogglePreRelease -> togglePreRelease(action.enabled)
            is CheckUpdateAction.ToggleAutoCheck -> toggleAutoCheck(action.enabled)
            CheckUpdateAction.CheckNow -> check()
            is CheckUpdateAction.DownloadConfirmed -> download(action.url)
        }
    }

    override fun onCleared() {
        checkJob?.cancel()
        preReleaseWrite?.cancel()
        autoCheckWrite?.cancel()
        super.onCleared()
    }

    private fun toggleAutoCheck(enabled: Boolean) {
        autoCheckWrite?.cancel()
        val write = repo.setAutoCheckEnabled(enabled)
        setState { copy(autoCheck = enabled) }
        autoCheckWrite = observeWrite(write) {
            setState { copy(autoCheck = repo.isAutoCheckEnabled()) }
        }
    }

    private fun togglePreRelease(enabled: Boolean) {
        preReleaseWrite?.cancel()
        val write = repo.setCheckPreRelease(enabled)
        applyPreRelease(enabled)
        preReleaseWrite = observeWrite(write) { applyPreRelease(repo.isCheckPreRelease()) }
    }

    private fun applyPreRelease(enabled: Boolean) {
        if (state.checkPreRelease == enabled) return
        checkJob?.cancel()
        setState { copy(checkPreRelease = enabled) }
    }

    private fun observeWrite(write: Deferred<Unit>, rollback: () -> Unit) = launch(onError = {
        rollback()
        toastError()
    }) {
        try {
            write.await()
        } finally {
            ensureActive()
        }
    }

    private fun download(url: String) {
        if (url.isEmpty()) toastError() else navigate(AppRoute.OpenUrl(url))
    }

    private fun check() {
        if (checkJob?.isActive == true) return
        val includePreRelease = state.checkPreRelease
        checkJob = launch(loading = true) {
            toast(R.string.update_checking_for_update)
            val update = try {
                repo.checkForUpdate(includePreRelease)
            } finally {
                ensureActive()
            }
            if (update == null) toastSuccess(R.string.update_already_latest_version)
            else platform(CheckUpdateEvent.UpdateAvailable(update))
        }
    }
}
