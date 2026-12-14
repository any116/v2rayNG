package com.v2ray.ang.ui.checkupdate

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.R
import com.v2ray.ang.dto.update.UpdateInfo
import com.v2ray.ang.ui.base.BaseScreen
import com.v2ray.ang.ui.components.AppTheme
import com.v2ray.ang.ui.components.AppTopBar
import com.v2ray.ang.ui.components.NavigationBarsSpacer
import com.v2ray.ang.ui.components.SettingsMenuItem
import com.v2ray.ang.ui.components.SettingsSwitchItem
import com.v2ray.ang.ui.components.VersionInfoBlock
import com.v2ray.ang.ui.components.verticalScrollbar

@Stable
private class UpdateDialogHost {

    var current by mutableStateOf<UpdateInfo?>(null)
        private set

    val show: (UpdateInfo) -> Unit = { current = it }

    val dismiss: () -> Unit = { current = null }
}

@Composable
fun CheckUpdateScreen(viewModel: CheckUpdateViewModel) {
    val dispatch = remember(viewModel) { viewModel::onAction }
    val onBack = remember(dispatch) { { dispatch(CheckUpdateAction.Back) } }
    val dialog = remember { UpdateDialogHost() }

    BaseScreen(
        viewModel = viewModel,
        onEvent = { event ->
            when (event) {
                is CheckUpdateEvent.UpdateAvailable -> {
                    dialog.show(event.update)
                    true
                }
                else -> false
            }
        },
        topBar = {
            val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
            AppTopBar(
                title = stringResource(R.string.update_check_for_update),
                onBackClick = onBack,
                isLoading = isLoading
            )
        }
    ) { uiState, onAction ->
        CheckUpdateContent(uiState, onAction)
        dialog.current?.let { update ->
            UpdateDialog(
                update = update,
                onConfirm = {
                    onAction(CheckUpdateAction.DownloadConfirmed(update.downloadUrl))
                    dialog.dismiss()
                },
                onDismiss = dialog.dismiss
            )
        }
    }
}

@Composable
private fun CheckUpdateContent(
    state: CheckUpdateUiState,
    onAction: (CheckUpdateAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScrollbar(scrollState)
            .verticalScroll(scrollState)
    ) {
        SettingsSwitchItem(
            icon = painterResource(R.drawable.ic_check_update_24dp),
            title = stringResource(R.string.update_auto_check),
            checked = state.autoCheck,
            onCheckedChange = { onAction(CheckUpdateAction.ToggleAutoCheck(it)) }
        )
        SettingsSwitchItem(
            icon = painterResource(R.drawable.ic_source_code_24dp),
            title = stringResource(R.string.update_check_pre_release),
            checked = state.checkPreRelease,
            onCheckedChange = { onAction(CheckUpdateAction.TogglePreRelease(it)) }
        )
        SettingsMenuItem(
            icon = painterResource(R.drawable.ic_check_update_24dp),
            title = stringResource(R.string.update_check_for_update),
            onClick = { onAction(CheckUpdateAction.CheckNow) }
        )
        VersionInfoBlock(versionText = state.versionText)
        NavigationBarsSpacer()
    }
}

// ===== previews =====

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CheckUpdateContentPreview() = AppTheme {
    CheckUpdateContent(
        state = CheckUpdateUiState(checkPreRelease = true, versionText = "v2.3.3 (26.2.6)"),
        onAction = {}
    )
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun UpdateDialogPreview() = AppTheme {
    UpdateDialog(
        update = UpdateInfo(
            version = "2.4.0",
            releaseNotes = "- Fixed a crash on startup\n".repeat(20),
            downloadUrl = "https://example.com/app.apk"
        ),
        onConfirm = {},
        onDismiss = {}
    )
}
