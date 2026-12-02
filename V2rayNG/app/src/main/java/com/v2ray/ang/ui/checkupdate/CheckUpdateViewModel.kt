package com.v2ray.ang.ui.checkupdate

import com.v2ray.ang.R
import com.v2ray.ang.data.repository.CheckUpdateRepository
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import javax.inject.Inject

@HiltViewModel
class CheckUpdateViewModel @Inject constructor(
    private val repo: CheckUpdateRepository
) : BaseViewModel<CheckUpdateUiState, CheckUpdateAction>(CheckUpdateUiState()) {

    private var checkJob: Job? = null
    private var checkingPreRelease: Boolean? = null
    private var preReleaseObserver: Job? = null

    init {
        val preRelease = repo.isCheckPreRelease()
        setState { copy(checkPreRelease = preRelease, versionText = repo.appVersionText()) }

        launch(onError = { /* the version line keeps the short form; launch already logged it */ }) {
            val text = repo.fullVersionText()
            setState { copy(versionText = text) }
        }

        check(preRelease)
    }

    override fun onAction(action: CheckUpdateAction) {
        when (action) {
            CheckUpdateAction.Back -> finishWith(BaseResult.Cancelled)
            is CheckUpdateAction.TogglePreRelease -> togglePreRelease(action.enabled)
            CheckUpdateAction.CheckNow -> check(state.checkPreRelease)
            is CheckUpdateAction.DownloadConfirmed -> download(action.url)
        }
    }

    override fun onCleared() {
        checkJob?.cancel()
        preReleaseObserver?.cancel()
        super.onCleared()
    }

    private fun togglePreRelease(enabled: Boolean) {
        preReleaseObserver?.cancel()
        val write = repo.setCheckPreRelease(enabled)
        applyPreRelease(enabled)
        preReleaseObserver = launch(onError = {
            applyPreRelease(repo.isCheckPreRelease())
            toastError()
        }) {
            try {
                write.await()
            } finally {
                ensureActive()
            }
        }
    }

    private fun applyPreRelease(enabled: Boolean) {
        if (state.checkPreRelease == enabled) return
        setState { copy(checkPreRelease = enabled) }
        if (checkJob?.isActive == true) check(enabled)
    }

    private fun download(url: String) {
        if (url.isEmpty()) toastError() else navigate(AppRoute.OpenUrl(url))
    }

    private fun check(includePreRelease: Boolean) {
        if (checkJob?.isActive == true && checkingPreRelease == includePreRelease) return
        checkJob?.cancel()
        checkingPreRelease = includePreRelease
        checkJob = launch(loading = true) {
            toast(R.string.update_checking_for_update)
            val result = try {
                repo.checkForUpdate(includePreRelease)
            } finally {
                ensureActive()
            }
            val url = result.downloadUrl
            val error = result.error
            when {
                result.hasUpdate && !url.isNullOrEmpty() -> platform(
                    CheckUpdateEvent.UpdateAvailable(
                        UpdateInfo(
                            version = result.latestVersion.orEmpty(),
                            releaseNotes = result.releaseNotes.orEmpty(),
                            downloadUrl = url
                        )
                    )
                )
                !error.isNullOrEmpty() -> toastError(error)
                result.hasUpdate -> toastError()
                else -> toastSuccess(R.string.update_already_latest_version)
            }
        }
    }
}
