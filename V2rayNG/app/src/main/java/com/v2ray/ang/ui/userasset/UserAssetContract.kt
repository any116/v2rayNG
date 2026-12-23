package com.v2ray.ang.ui.userasset

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.v2ray.ang.dto.userasset.AssetFileData
import com.v2ray.ang.ui.base.BaseAction
import com.v2ray.ang.ui.base.BaseEvent
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseUiState

/**
 * Display model of one asset row.
 */
@Immutable
data class AssetRow(
    val guid: String,
    val remarks: String,
    val properties: String,
    /** Built-in and file-imported assets have no editable URL. */
    val editable: Boolean
)

/** Foreground bulk-download progress. Lives in a state slice, never in [UserAssetUiState]. */
@Immutable
data class AssetDownloadProgress(val done: Int, val total: Int) {
    val fraction: Float get() = if (total <= 0) 0f else done.toFloat() / total
}

@Immutable
data class UserAssetUiState(
    val assets: List<AssetRow> = emptyList(),
    val geoSources: List<String> = emptyList(),
    val geoSource: String = "",
) : BaseUiState

sealed interface UserAssetDialog {
    /** Carries the remark so the confirmation text needs no lookup back into the list. */
    @Immutable
    data class ConfirmRemove(val guid: String, val remarks: String) : UserAssetDialog
}

/** The complete set of user intents of the asset list screen. */
sealed interface UserAssetAction : BaseAction {
    data object Back : UserAssetAction
    data class GeoSourceSelected(val value: String) : UserAssetAction

    data object AddFileClicked : UserAssetAction
    data object AddUrlClicked : UserAssetAction
    data object ScanQrCodeClicked : UserAssetAction
    data class FileSelected(val uri: Uri?) : UserAssetAction

    data object DownloadClicked : UserAssetAction
    data class Edit(val guid: String) : UserAssetAction
    data class RemoveClicked(val guid: String) : UserAssetAction
    data class RemoveConfirmed(val guid: String, val remarks: String) : UserAssetAction

    data class ResultReceived(val result: BaseResult) : UserAssetAction
}

/** Platform events; consumed by the screen through `LocalPlatformActions`. */
sealed interface UserAssetEvent : BaseEvent.Platform {
    data object PickFile : UserAssetEvent
    data class ShowRemoveDialog(val guid: String, val remarks: String) : UserAssetEvent
}

// ===== Asset URL editor =====

/** Immutable input captured synchronously from the UI when Save is clicked. */
@Immutable
data class AssetForm(val remarks: String = "", val url: String = "")

enum class AssetField { REMARKS, URL }

@Immutable
data class AssetFieldError(val message: Int, val submittedValue: String)

internal fun AssetForm.textValues(): Map<String, String> = mapOf(
    AssetField.REMARKS.name to remarks,
    AssetField.URL.name to url
)

@Immutable
data class UserAssetUrlUiState(
    val assetId: String = "",
    val initialForm: AssetForm? = null,
    val isReady: Boolean = false,
    val fieldErrors: Map<AssetField, AssetFieldError> = emptyMap()
) : BaseUiState {
    val isEdit: Boolean get() = assetId.isNotEmpty()
}

sealed interface UserAssetUrlAction : BaseAction {
    data class Save(val form: AssetForm) : UserAssetUrlAction
    data object Back : UserAssetUrlAction
    data object DeleteClicked : UserAssetUrlAction
    data object DialogConfirm : UserAssetUrlAction
    data object DialogDismiss : UserAssetUrlAction
}

sealed interface UserAssetUrlEvent : BaseEvent.Platform {
    data object ShowDeleteDialog : UserAssetUrlEvent
}

// ====== Mapping helpers ======

/** Projects repository data onto the stable model the list renders. */
fun List<AssetFileData>.toAssetRows(): List<AssetRow> = map { assetFile ->
    AssetRow(
        guid = assetFile.guid,
        remarks = assetFile.remarks,
        properties = assetFile.properties,
        editable = !assetFile.locked && !assetFile.isLocalFile
    )
}
