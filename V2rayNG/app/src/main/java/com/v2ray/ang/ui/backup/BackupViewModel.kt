package com.v2ray.ang.ui.backup

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.v2ray.ang.R
import com.v2ray.ang.dto.backup.WebDavConfigData
import com.v2ray.ang.data.repository.BackupRepository
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseText
import com.v2ray.ang.ui.base.BaseViewModel
import com.v2ray.ang.ui.components.ToastType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val repo: BackupRepository,
    savedStateHandle: SavedStateHandle
) : BaseViewModel<BackupUiState, BackupAction>(BackupUiState()) {

    private val recovery = savedStateHandle.toRoute<AppRoute.Backup>().recovery

    /** File transfers are refused while one is running: two of them would race over the cache. */
    private var transferJob: Job? = null

    /** Settings writes are chained instead of refused */
    private var saveJob: Job? = null

    /** Not part of UiState: nothing renders it, it only decides the result handed back on exit. */
    private var restored = false

    private val busy: Boolean get() = transferJob?.isActive == true

    init {
        launch(onError = {}) { repo.cleanWorkDir() }
        launch(onError = {
            setState { copy(isWebDavLoadFinished = true) }
        }) {
            val form = repo.loadWebDav().toForm()
            setState { acceptInitialWebDav(form) }
        }
    }

    override fun onAction(action: BackupAction) {
        when (action) {
            BackupAction.Back -> exit()

            BackupAction.BackupClicked -> openChannelPicker(restoring = false)
            BackupAction.RestoreClicked -> openChannelPicker(restoring = true)
            BackupAction.ShareClicked -> share()

            BackupAction.WebDavClicked -> openWebDavEditor()
            is BackupAction.SaveWebDav -> if (state.isWebDavLoadFinished) {
                if (busy) toastInfo(R.string.msg_dialog_progress) else saveWebDav(action.snapshot)
            }

            BackupAction.CleanupClicked -> openCleanupConfirmation()
            BackupAction.CleanupConfirmed -> cleanProfiles()

            is BackupAction.ChannelSelected -> onChannelSelected(action.channel, action.restoring)

            is BackupAction.ExportUriSelected -> action.uri?.let(::exportTo)
            is BackupAction.ImportUriSelected -> action.uri?.let(::restoreFrom)
            is BackupAction.ShareResult -> onShareResult(action.path, action.ok)
        }
    }

    // ===== exit =====

    private fun exit() {
        if (busy) return toastInfo(R.string.msg_dialog_progress)
        launch(onError = {}) {
            // A confirmed WebDAV save must reach the disk even if the user leaves immediately.
            saveJob?.join()
            finishWith(
                if (restored) {
                    BaseResult.Changed(restartService = true, refreshList = true)
                } else {
                    BaseResult.Cancelled
                }
            )
        }
    }

    // ===== dialogs =====

    private fun openChannelPicker(restoring: Boolean) {
        if (busy) return toastInfo(R.string.msg_dialog_progress)
        if (saveJob?.isActive == true) return toastInfo(R.string.msg_dialog_progress)
        platform(BackupEvent.ShowChannelPicker(restoring))
    }

    private fun openWebDavEditor() {
        if (busy) return toastInfo(R.string.msg_dialog_progress)
        if (!state.isWebDavLoadFinished) return toastInfo(R.string.msg_dialog_progress)
        if (saveJob?.isActive == true) return toastInfo(R.string.msg_dialog_progress)
        platform(BackupEvent.ShowWebDavEditor)
    }

    private fun openCleanupConfirmation() {
        if (busy) return toastInfo(R.string.msg_dialog_progress)
        platform(BackupEvent.ShowCleanupConfirmation)
    }

    // ===== channel dispatch =====

    private fun onChannelSelected(channel: BackupChannel, restoring: Boolean) = when (channel) {
        BackupChannel.LOCAL -> if (restoring) {
            platform(BackupEvent.PickFile)
        } else {
            transfer { platform(BackupEvent.CreateDocument(repo.defaultFileName())) }
        }

        BackupChannel.WEBDAV -> if (restoring) restoreViaWebDav() else backupViaWebDav()
    }

    // ===== WebDAV settings =====

    private fun saveWebDav(snapshot: WebDavConfigData) {
        if (recovery) {
            setState { copy(webDav = snapshot.toForm()) }
            platform(BackupEvent.WebDavSaved)
            return
        }
        val previous = saveJob
        saveJob = launch {
            withContext(NonCancellable) {
                previous?.join()
                repo.saveWebDav(snapshot)
                setState { copy(webDav = snapshot.toForm()) }
            }
            platform(BackupEvent.WebDavSaved)
            toastSuccess()
        }
    }

    private fun requireWebDav(): WebDavForm? {
        if (!state.isWebDavLoadFinished || saveJob?.isActive == true) {
            toastInfo(R.string.msg_dialog_progress)
            return null
        }
        val form = state.webDav
        if (!form.configured) {
            toastError(R.string.title_webdav_config_setting_unknown)
            return null
        }
        return form
    }

    // ===== backup =====

    private fun exportTo(uri: Uri) = transfer {
        val zip = repo.packToCache() ?: return@transfer toastError()
        try {
            if (repo.exportTo(zip, uri)) toastSuccess() else toastError()
        } finally {
            repo.discard(zip)
        }
    }

    private fun share() = transfer {
        val zip = repo.packToCache() ?: return@transfer toastError()
        platform(BackupEvent.ShareFile(zip.absolutePath))
    }

    private fun onShareResult(path: String, ok: Boolean) {
        if (ok) return
        toastError()
        launch(onError = {}) { repo.discard(File(path)) }
    }

    private fun backupViaWebDav() {
        val form = requireWebDav() ?: return
        transfer {
            val zip = repo.packToCache() ?: return@transfer toastError()
            try {
                if (repo.uploadBackup(form.toConfig(), zip)) toastSuccess() else toastError()
            } finally {
                repo.discard(zip)
            }
        }
    }

    // ===== restore =====

    private fun restoreFrom(uri: Uri) = transfer {
        val zip = repo.importToCache(uri) ?: return@transfer toastError()
        applyRestore(zip)
    }

    private fun restoreViaWebDav() {
        val form = requireWebDav() ?: return
        transfer {
            val zip = repo.downloadBackup(form.toConfig()) ?: return@transfer toastError()
            applyRestore(zip)
        }
    }

    private suspend fun applyRestore(zip: File) {
        val ok = try {
            repo.restore(zip)
        } finally {
            repo.discard(zip)
        }
        if (!ok) return toastError()
        restored = true
        val form = repo.loadWebDav().toForm()
        setState { copy(webDav = form, isWebDavLoaded = true, isWebDavLoadFinished = true) }
        toastSuccess()
    }

    // ===== cleanup =====

    /** Failures propagate to `launch`'s onError, which logs through LogUtil and toasts once. */
    private fun cleanProfiles() = launch(loading = true) {
        val removed = repo.cleanupProfiles()
        toast(BaseText.of(R.string.toast_profile_storage_cleanup, removed), ToastType.SUCCESS)
    }

    // ===== plumbing =====

    private fun transfer(block: suspend () -> Unit) {
        if (busy) return toastInfo(R.string.msg_dialog_progress)
        transferJob = launch(loading = true) { block() }
    }

    override fun onCleared() {
        transferJob?.cancel()
        saveJob?.cancel()
        transferJob = null
        saveJob = null
        super.onCleared()
    }
}
