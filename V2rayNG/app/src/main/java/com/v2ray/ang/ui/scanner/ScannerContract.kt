package com.v2ray.ang.ui.scanner

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.v2ray.ang.ui.base.BaseAction
import com.v2ray.ang.ui.base.BaseEvent
import com.v2ray.ang.ui.base.BaseUiState

enum class ScannerMode {
    Idle, RequestingPermission, Camera, PickingImage, DecodingImage, Finished
}

@Immutable
data class ScannerUiState(
    val mode: ScannerMode = ScannerMode.Idle,
    val cameraSession: Long = 0L,
    val hasTorch: Boolean = false,
    val torchEnabled: Boolean = false
) : BaseUiState

sealed interface ScannerAction : BaseAction {
    data object Back : ScannerAction
    data object StartScanClicked : ScannerAction
    data object StopScanClicked : ScannerAction
    data class CameraPermissionResult(val granted: Boolean) : ScannerAction
    data class CameraReady(val session: Long, val hasTorch: Boolean) : ScannerAction
    data class CameraFailed(val session: Long) : ScannerAction
    data object ToggleTorch : ScannerAction
    data object PickImageClicked : ScannerAction
    data class ImageSelected(val uri: Uri?) : ScannerAction
    data class Decoded(val session: Long, val text: String) : ScannerAction
}

sealed interface ScannerEvent : BaseEvent.Platform {
    data object RequestCameraPermission : ScannerEvent
    data object PickImage : ScannerEvent
}
