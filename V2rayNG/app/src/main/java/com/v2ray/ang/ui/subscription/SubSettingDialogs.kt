package com.v2ray.ang.ui.subscription

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.v2ray.ang.R
import com.v2ray.ang.dto.subscription.SubUpdateOptions
import com.v2ray.ang.ui.components.DeleteConfirmDialog
import com.v2ray.ang.ui.components.QRCodeDialog
import com.v2ray.ang.ui.components.SelectListDialog
import com.v2ray.ang.ui.components.SubUpdateOptionsDialog

sealed interface SubDialog {
    @Immutable
    data class UpdateOptions(val subscription: SubRow?) : SubDialog
    @Immutable
    data class Share(val url: String) : SubDialog
    @Immutable
    data class QrCode(val bitmap: Bitmap) : SubDialog
    @Immutable
    data class ConfirmRemove(val subId: String, val remarks: String) : SubDialog
}

@Stable
class SubDialogHost(private val onAction: (SubAction) -> Unit) {
    var current by mutableStateOf<SubDialog?>(null)
        private set

    var confirmRemove by mutableStateOf(false)

    val show: (SubDialog) -> Unit = { current = it }
    val dismiss: () -> Unit = { current = null }

    val requestRemove: (SubRow) -> Unit = { row ->
        if (confirmRemove) current = SubDialog.ConfirmRemove(row.guid, row.remarks)
        else onAction(SubAction.RemoveConfirmed(row.guid))
    }
}

@Composable
fun rememberSubDialogHost(onAction: (SubAction) -> Unit): SubDialogHost =
    remember(onAction) { SubDialogHost(onAction) }

@Composable
fun SubDialogs(
    host: SubDialogHost,
    updateOptions: SubUpdateOptions,
    onAction: (SubAction) -> Unit
) {
    when (val dialog = host.current) {
        is SubDialog.Share -> SelectListDialog(
            options = ShareMethod.entries,
            optionText = { method ->
                when (method) {
                    ShareMethod.QR_CODE -> stringResource(R.string.share_subscription_qrcode)
                    ShareMethod.CLIPBOARD -> stringResource(R.string.share_subscription_clipboard)
                }
            },
            onSelected = { method ->
                host.dismiss()
                onAction(SubAction.ShareMethodSelected(method, dialog.url))
            },
            onDismiss = host.dismiss
        )
        is SubDialog.QrCode -> QRCodeDialog(
            bitmap = dialog.bitmap,
            onDismiss = host.dismiss
        )
        is SubDialog.ConfirmRemove -> DeleteConfirmDialog(
            message = stringResource(R.string.confirm_delete_subscription_group),
            targetName = dialog.remarks.ifBlank { dialog.subId },
            onConfirm = { onAction(SubAction.RemoveConfirmed(dialog.subId)) },
            onDismiss = host.dismiss
        )
        is SubDialog.UpdateOptions -> SubUpdateOptionsDialog(
            options = updateOptions,
            title = dialog.subscription?.let { it.remarks.ifBlank { it.guid } }
                ?: stringResource(R.string.title_sub_update_more_settings),
            showUpdateSubscription = dialog.subscription == null,
            onOptionsChanged = { onAction(SubAction.UpdateOptionsChanged(it)) },
            onConfirm = { onAction(SubAction.ConfirmUpdateOptions(dialog.subscription?.guid)) },
            onDismiss = {
                host.dismiss()
                onAction(SubAction.DismissUpdateOptions)
            }
        )
        null -> Unit
    }
}

