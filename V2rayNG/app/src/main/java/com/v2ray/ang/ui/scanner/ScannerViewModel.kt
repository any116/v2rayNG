package com.v2ray.ang.ui.scanner

import android.net.Uri
import androidx.annotation.MainThread
import com.v2ray.ang.R
import com.v2ray.ang.data.repository.ScannerRepository
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import javax.inject.Inject

@HiltViewModel
class ScannerViewModel @Inject constructor(
    private val repo: ScannerRepository
) : BaseViewModel<ScannerUiState, ScannerAction>(ScannerUiState()) {

    private var decodeJob: Job? = null
    private var resumeCameraAfterImage = false

    init {
        requestCameraPermission()
    }

    @MainThread
    override fun onAction(action: ScannerAction) {
        when (action) {
            ScannerAction.Back -> finish(BaseResult.Cancelled)
            ScannerAction.StartScanClicked -> requestCameraPermission()
            ScannerAction.StopScanClicked -> if (state.mode == ScannerMode.Camera) changeMode(ScannerMode.Idle)
            is ScannerAction.CameraPermissionResult -> onCameraPermissionResult(action.granted)
            is ScannerAction.CameraReady -> if (isCurrentCamera(action.session)) {
                setState { copy(hasTorch = action.hasTorch, torchEnabled = torchEnabled && action.hasTorch) }
            }
            is ScannerAction.CameraFailed -> if (isCurrentCamera(action.session)) {
                changeMode(ScannerMode.Idle)
                toastError()
            }
            ScannerAction.ToggleTorch -> setState {
                if (mode == ScannerMode.Camera && hasTorch) copy(torchEnabled = !torchEnabled) else this
            }
            ScannerAction.PickImageClicked -> pickImage()
            is ScannerAction.ImageSelected -> onImageSelected(action.uri)
            is ScannerAction.Decoded -> if (isCurrentCamera(action.session)) succeed(action.text)
        }
    }

    private fun changeMode(next: ScannerMode) = setState {
        copy(
            mode = next,
            cameraSession = if (next == ScannerMode.Camera) cameraSession + 1 else cameraSession,
            hasTorch = false,
            torchEnabled = false
        )
    }

    private fun isCurrentCamera(session: Long): Boolean =
        state.mode == ScannerMode.Camera && state.cameraSession == session

    private fun requestCameraPermission() {
        if (state.mode != ScannerMode.Idle) return
        changeMode(ScannerMode.RequestingPermission)
        platform(ScannerEvent.RequestCameraPermission)
    }

    private fun onCameraPermissionResult(granted: Boolean) {
        if (state.mode != ScannerMode.RequestingPermission) return
        changeMode(if (granted) ScannerMode.Camera else ScannerMode.Idle)
    }

    private fun pickImage() {
        val mode = state.mode
        if (mode != ScannerMode.Camera && mode != ScannerMode.Idle) return
        resumeCameraAfterImage = mode == ScannerMode.Camera
        changeMode(ScannerMode.PickingImage)
        platform(ScannerEvent.PickImage)
    }

    private fun onImageSelected(uri: Uri?) {
        if (state.mode != ScannerMode.PickingImage) return
        if (uri == null) {
            resumeAfterImage()
            return
        }
        changeMode(ScannerMode.DecodingImage)
        decodeJob = launch(loading = true, onError = { onImageDecodeFailed() }) {
            val text = repo.decodeQrCode(uri)
            if (state.mode != ScannerMode.DecodingImage) return@launch
            if (text.isNullOrEmpty()) onImageDecodeFailed() else succeed(text)
        }
    }

    private fun onImageDecodeFailed() {
        if (state.mode != ScannerMode.DecodingImage) return
        resumeAfterImage()
        toastError(R.string.toast_decoding_failed)
    }

    private fun resumeAfterImage() {
        changeMode(if (resumeCameraAfterImage) ScannerMode.Camera else ScannerMode.Idle)
        resumeCameraAfterImage = false
    }

    private fun succeed(text: String) = finish(BaseResult.Selected(values = listOf(text)))

    private fun finish(result: BaseResult) {
        if (state.mode == ScannerMode.Finished) return
        changeMode(ScannerMode.Finished)
        if (result == BaseResult.Cancelled) decodeJob?.cancel()
        finishWith(result)
    }

    override fun onCleared() {
        decodeJob?.cancel()
        super.onCleared()
    }
}
