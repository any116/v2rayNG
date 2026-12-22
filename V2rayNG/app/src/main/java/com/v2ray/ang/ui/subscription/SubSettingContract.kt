package com.v2ray.ang.ui.subscription

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.v2ray.ang.data.entities.SubscriptionItem
import com.v2ray.ang.dto.subscription.SubUpdateOptions
import com.v2ray.ang.ui.base.BaseAction
import com.v2ray.ang.ui.base.BaseEvent
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseUiState
import com.v2ray.ang.util.Utils

enum class ShareMethod {
    QR_CODE,
    CLIPBOARD
}

@Immutable
data class SubRow(
    val guid: String,
    val remarks: String,
    val url: String,
    val lastUpdatedText: String,
    val enabled: Boolean
) {
    val hasUrl: Boolean get() = url.isNotEmpty()
}

@Immutable
data class SubUpdateProgress(val done: Int, val total: Int) {
    val fraction: Float get() = if (total <= 0) 0f else done.toFloat() / total
}

@Immutable
data class SubUiState(
    val subscriptions: List<SubRow> = emptyList(),
    val updateOptions: SubUpdateOptions = SubUpdateOptions(),
    val confirmRemove: Boolean = false
) : BaseUiState

sealed interface SubAction : BaseAction {
    data object Back : SubAction
    data object Add : SubAction
    data class Edit(val subId: String) : SubAction
    data class RemoveConfirmed(val subId: String) : SubAction
    data class ToggleEnabled(val subId: String, val enabled: Boolean) : SubAction
    data class Move(val fromId: String, val toId: String) : SubAction

    data object UpdateSubscriptions : SubAction
    data class UpdateOne(val subId: String) : SubAction
    data class UpdateOptionsChanged(val options: SubUpdateOptions) : SubAction
    data class OpenUpdateOptions(val subId: String? = null) : SubAction
    data class ConfirmUpdateOptions(val subId: String?) : SubAction
    data object DismissUpdateOptions : SubAction
    data class ShareClicked(val url: String) : SubAction
    data class ShareMethodSelected(val method: ShareMethod, val url: String) : SubAction
    data class ResultReceived(val result: BaseResult) : SubAction
}

sealed interface SubEvent : BaseEvent.Platform {
    data class ShowUpdateOptions(val subscription: SubRow?) : SubEvent
    data class ShowShare(val url: String) : SubEvent
    data class ShowQrCode(val bitmap: Bitmap) : SubEvent
    data object CloseUpdateOptions : SubEvent
}

@Stable
class SubRowCallbacks(
    val onShare: (String) -> Unit,
    val onEdit: (String) -> Unit,
    val onRemove: (SubRow) -> Unit,
    val onToggle: (String, Boolean) -> Unit,
    val onUpdate: (String) -> Unit,
    val onUpdateOptions: (String) -> Unit
)

fun List<SubscriptionItem>.toSubRows(): List<SubRow> = map { item ->
    SubRow(
        guid = item.guid,
        remarks = item.remarks,
        url = item.url,
        lastUpdatedText = Utils.formatTimestamp(item.lastUpdated),
        enabled = item.enabled
    )
}

