package com.v2ray.ang.ui.main

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Immutable
import com.v2ray.ang.contracts.ServiceStartResult
import com.v2ray.ang.dto.connection.ConnectionTestResult
import com.v2ray.ang.dto.profile.GroupMapItem
import com.v2ray.ang.dto.profile.ServerScrollPosition
import com.v2ray.ang.dto.subscription.SubUpdateOptions
import com.v2ray.ang.dto.update.UpdateInfo
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.ui.base.BaseAction
import com.v2ray.ang.ui.base.BaseEvent
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseRoute
import com.v2ray.ang.ui.base.BaseUiState

@Immutable
data class LocateTarget(
    val groupId: String,
    val index: Int
)

@Immutable
sealed interface MainStatus {
    data object Disconnected : MainStatus
    data object Connected : MainStatus
    data object Testing : MainStatus
    data class TestProgress(val progress: String) : MainStatus
    data class ConnectionTest(val result: ConnectionTestResult) : MainStatus
}

@Immutable
data class MainUiState(
    val groups: List<GroupMapItem> = emptyList(),
    val selectedGroupId: String = "",
    val selectedGuid: String? = null,
    val isRunning: Boolean = false,
    val isTesting: Boolean = false,
    val status: MainStatus = MainStatus.Disconnected,
    val updateOptions: SubUpdateOptions = SubUpdateOptions(),
    val confirmRemove: Boolean = false,
    val doubleColumnDisplay: Boolean = false,
    val isSearchActive: Boolean = false,
    /** Requested SQL filter; the root UI owns the input buffer and selection. */
    val searchQuery: String = "",
    val updateVersion: String? = null
) : BaseUiState {
    val isFiltering: Boolean get() = searchQuery.isNotBlank()
    internal val isUnfilteredAllGroups: Boolean get() = selectedGroupId.isEmpty() && searchQuery.isEmpty()
}

sealed interface MainAction : BaseAction {
    data object Initialize : MainAction
    data object CheckForUpdates : MainAction
    data class ScreenVisibilityChanged(val visible: Boolean) : MainAction

    /**
     * The first list page has settled (rows, an empty result, or an error) — or the group list
     * itself is empty, so no page will ever compose. Gates the deferred prepare() work and
     * reportFullyDrawn(); repeats are ignored by the ViewModel.
     */
    data object FirstPageShown : MainAction
    data object RefreshGroups : MainAction
    data object ToggleService : MainAction
    data class ServiceStartCompleted(val result: ServiceStartResult) : MainAction
    data object RestartService : MainAction
    data object StatusBarClick : MainAction
    data object TestAllServers : MainAction
    data object TestRealAllServers : MainAction
    data object CancelTesting : MainAction
    data object RemoveAllServers : MainAction
    data object RemoveDuplicateServers : MainAction
    data object RemoveInvalidServers : MainAction
    data object SortByTestResults : MainAction
    data object UpdateSubscriptions : MainAction
    data object OpenUpdateOptions : MainAction
    data class UpdateOptionsChanged(val options: SubUpdateOptions) : MainAction
    data class ConfirmUpdateOptions(val groupId: String) : MainAction
    data object ExportAll : MainAction
    data object ImportFromQrCode : MainAction
    data object ImportFromClipboard : MainAction
    data object ImportFromFile : MainAction
    data class ConfigFileSelected(val uri: Uri, val groupId: String) : MainAction
    data class ImportBatchConfig(val configText: String) : MainAction
    data class SelectGroup(val groupId: String) : MainAction
    data class SelectServer(val guid: String) : MainAction
    data class RemoveServer(val guid: String) : MainAction
    data class MoveServer(val groupId: String, val movedGuid: String, val toIndex: Int) : MainAction
    data class Search(val query: String) : MainAction
    data class SetSearchActive(val active: Boolean) : MainAction
    data object LocateSelectedServer : MainAction
    data object LocateFailed : MainAction

    /** Looks up a saved viewport's row in its original SQL filter without changing the selected group. */
    data class RestoreScrollAnchor(
        val requestId: String,
        val groupId: String,
        val guid: String,
        val query: String
    ) : MainAction
    data class CancelScrollAnchorRestore(val requestId: String) : MainAction

    data class CheckpointScrollPosition(
        val groupId: String,
        val isGrid: Boolean,
        val position: ServerScrollPosition
    ) : MainAction
    data class AddServer(val configType: EConfigType) : MainAction
    data class EditServer(val guid: String, val configType: EConfigType) : MainAction
    data class ShareQrCode(val guid: String) : MainAction
    data class ShareClipboard(val guid: String) : MainAction
    data class ShareFullContent(val guid: String) : MainAction
    data class Navigate(val route: BaseRoute) : MainAction
    data object OpenPromotion : MainAction
    data class ResultReceived(val result: BaseResult) : MainAction
}

sealed interface MainEvent : BaseEvent.Platform {
    data class StartService(
        val requireVpnPermission: Boolean,
        val requireLocalNetwork: Boolean
    ) : MainEvent
    data object StopService : MainEvent
    data class RestartService(
        val stopFirst: Boolean,
        val requireVpnPermission: Boolean,
        val requireLocalNetwork: Boolean
    ) : MainEvent
    data class PickConfigFile(val groupId: String) : MainEvent
    data class ShowUpdateOptions(val groupId: String) : MainEvent
    data object CloseUpdateOptions : MainEvent
    data class ShowQrCode(val bitmap: Bitmap) : MainEvent
    data class LocateProfile(val target: LocateTarget) : MainEvent
    data class ScrollToTop(val groupId: String) : MainEvent

    /** Correlated, one-shot lookup response; null means the saved row no longer belongs to the scope. */
    data class ScrollAnchorResolved(val requestId: String, val index: Int?) : MainEvent

    /** Host calls Activity.reportFullyDrawn(); emitted at most once per ViewModel. */
    data object ReportFullyDrawn : MainEvent
    data class UpdateAvailable(val update: UpdateInfo) : MainEvent
}
