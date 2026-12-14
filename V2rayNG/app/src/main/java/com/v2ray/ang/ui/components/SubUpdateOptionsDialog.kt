package com.v2ray.ang.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.v2ray.ang.R
import com.v2ray.ang.dto.subscription.SubUpdateOptions

/** Shared manual-update options; persistence and the captured target scope belong to the caller. */
@Composable
fun SubUpdateOptionsDialog(
    options: SubUpdateOptions,
    title: String?,
    showUpdateSubscription: Boolean = true,
    onOptionsChanged: (SubUpdateOptions) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = if (title != null) { { Text(title) } } else null,
        text = {
            val scrollState = rememberScrollState()
            Column(Modifier.verticalScroll(scrollState).verticalScrollbar(scrollState)) {
                if (showUpdateSubscription) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.title_sub_update),
                        checked = options.updateSubscription,
                        onCheckedChange = {
                            onOptionsChanged(options.copy(updateSubscription = it))
                        }
                    )
                }
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_auto_test_after_update_subscription),
                    summary = stringResource(R.string.summary_pref_auto_test_after_update_subscription),
                    checked = options.autoTestAfterUpdate,
                    onCheckedChange = {
                        onOptionsChanged(options.copy(autoTestAfterUpdate = it))
                    }
                )
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_auto_remove_invalid_after_test),
                    summary = stringResource(R.string.summary_pref_auto_remove_invalid_after_test),
                    checked = options.autoRemoveInvalid,
                    enabled = options.autoTestAfterUpdate,
                    onCheckedChange = {
                        onOptionsChanged(options.copy(autoRemoveInvalid = it))
                    }
                )
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_auto_sort_after_test),
                    summary = stringResource(R.string.summary_pref_auto_sort_after_test),
                    checked = options.autoSortAfterTest,
                    enabled = options.autoTestAfterUpdate,
                    onCheckedChange = {
                        onOptionsChanged(options.copy(autoSortAfterTest = it))
                    }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        containerColor = MaterialTheme.colorScheme.surface
    )
}
