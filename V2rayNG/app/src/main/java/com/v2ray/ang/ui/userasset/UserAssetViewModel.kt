package com.v2ray.ang.ui.userasset

import android.net.Uri
import com.v2ray.ang.R
import com.v2ray.ang.data.repository.AssetImportResult
import com.v2ray.ang.data.repository.UserAssetRepository
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseText
import com.v2ray.ang.ui.base.BaseViewModel
import com.v2ray.ang.util.UserAssetInput
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/**
 * Geo-file downloads run with a determinate top-bar progress and a final result toast.
 */
@HiltViewModel
class UserAssetViewModel @Inject constructor(
    private val repo: UserAssetRepository
) : BaseViewModel<UserAssetUiState, UserAssetAction>(UserAssetUiState()) {

    /** Only decides which [BaseResult] Back answers with. */
    private var changed = false

    /** Back can be pressed again before the destination actually pops. */
    private var finishing = false

    private var sourceWrite: Job? = null
    private var sourceRevision = 0L

    private val _downloadProgress = MutableStateFlow<AssetDownloadProgress?>(null)

    /**
     * Read-only state slice. Progress ticks once per file.
     */
    val downloadProgress: StateFlow<AssetDownloadProgress?> = _downloadProgress.asStateFlow()

    init {
        setState { copy(geoSources = repo.geoSources(), geoSource = repo.geoSource()) }
        observeAssets()
    }

    /** Room drives the list; there is no manual reload any more. */
    private fun observeAssets() = launch(onError = { toastError() }) {
        repo.observeAssets().collect { files ->
            setState { copy(assets = files.toAssetRows()) }
        }
    }

    override fun onAction(action: UserAssetAction) {
        when (action) {
            UserAssetAction.Back -> finish()

            is UserAssetAction.GeoSourceSelected -> selectGeoSource(action.value)

            UserAssetAction.AddFileClicked -> platform(UserAssetEvent.PickFile)
            UserAssetAction.ScanQrCodeClicked -> navigate(AppRoute.Scanner)
            UserAssetAction.AddUrlClicked -> navigate(AppRoute.UserAssetUrl())

            // A null uri means the picker was dismissed, which is not a failure worth reporting.
            is UserAssetAction.FileSelected -> action.uri?.let(::importFile)

            UserAssetAction.DownloadClicked -> download()

            is UserAssetAction.Edit -> navigate(AppRoute.UserAssetUrl(assetId = action.guid))

            is UserAssetAction.RemoveClicked -> askRemove(action.guid)

            UserAssetAction.DialogConfirm -> confirmDialog()
            UserAssetAction.DialogDismiss -> setState { copy(dialog = null) }

            is UserAssetAction.ResultReceived -> handleResult(action.result)
        }
    }

    private fun handleResult(result: BaseResult) {
        if (result is BaseResult.Selected) {
            result.values.firstOrNull()?.let(::importFromQrCode)
        } else if (result.isOk) {
            changed = true
        }
    }

    // ===== Geo source =====

    private fun selectGeoSource(value: String) {
        if (value == state.geoSource) return
        setState { copy(geoSource = value) }
        val revision = ++sourceRevision
        val previous = sourceWrite
        sourceWrite = launch(loading = true, onError = {
            if (sourceRevision == revision) setState { copy(geoSource = repo.geoSource()) }
            toastError()
        }) {
            previous?.join()
            repo.setGeoSource(value)
            changed = true
        }
    }

    // ===== Import =====

    private fun importFile(uri: Uri) = launch(loading = true) {
        when (repo.importFile(uri)) {
            AssetImportResult.SUCCESS -> {
                changed = true
                toastSuccess()
            }

            AssetImportResult.DUPLICATE -> toastError(R.string.msg_remark_is_duplicate)
            AssetImportResult.FAILURE -> toastError(R.string.toast_asset_copy_failed)
        }
    }

    private fun importFromQrCode(text: String?) {
        if (UserAssetInput.url(text) == null) {
            toastError(R.string.toast_invalid_url)
            return
        }
        navigate(AppRoute.UserAssetUrl(qrCodeUrl = text.orEmpty().trim()))
    }

    // ===== Delete =====

    private fun askRemove(guid: String) {
        val target = state.assets.firstOrNull { it.guid == guid } ?: return
        setState { copy(dialog = UserAssetDialog.ConfirmRemove(target.guid, target.remarks)) }
    }

    private fun confirmDialog() {
        when (val dialog = state.dialog) {
            is UserAssetDialog.ConfirmRemove -> {
                setState { copy(dialog = null) }
                remove(dialog.guid, dialog.remarks)
            }

            null -> Unit
        }
    }

    private fun remove(guid: String, remarks: String) = launch(loading = true) {
        repo.removeAssetWithFile(guid, remarks)
        changed = true
        toastSuccess()
    }

    // ===== Download =====

    private fun download() {
        if (!_downloadProgress.compareAndSet(null, AssetDownloadProgress(0, 0))) return
        val source = state.geoSource
        launch(loading = true) {
            try {
                toastInfo(R.string.msg_downloading_content)
                val success = repo.downloadAll(source) { done, total ->
                    _downloadProgress.value = AssetDownloadProgress(done, total)
                }
                if (success > 0) {
                    changed = true
                    toast(BaseText.of(R.string.title_update_asset_count, success))
                } else {
                    toastError()
                }
            } finally {
                _downloadProgress.value = null
            }
        }
    }

    // ===== Finishing =====

    private fun finish() {
        if (finishing) return
        finishing = true
        launch {
            sourceWrite?.join()
            finishWith(if (changed) BaseResult.Changed(refreshList = true) else BaseResult.Cancelled)
        }
    }
}
