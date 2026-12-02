package com.v2ray.ang.ui.scanner

import android.content.res.Configuration
import android.util.Rational
import android.view.Surface
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview as CameraPreview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.viewfinder.core.ImplementationMode
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.ui.components.AppTheme
import com.v2ray.ang.ui.components.LocalAppColors
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors
import android.util.Size as TargetSize

private val ScanBoxSize = 250.dp
private val CornerLength = 24.dp
private val CornerThickness = 3.dp
private val OverlayHintOffset = 24.dp
private const val CameraScrimAlpha = 0.5f
private const val AnalysisWidth = 1280
private const val AnalysisHeight = 720

/**
 * Overlay for the camera preview: dimming with a clear scan box, corner marks and a hint.
 *
 * The scrim is punched through with [BlendMode.Clear], which only reveals the camera because the
 * viewfinder below uses [ImplementationMode.EXTERNAL] (a SurfaceView behind the window). Switching
 * the viewfinder to EMBEDDED would turn the hole black - keep the two in sync.
 */
@Composable
private fun ScannerOverlay(scanBoxSize: Dp, modifier: Modifier = Modifier) {
    val scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = CameraScrimAlpha)
    val cornerColor = MaterialTheme.colorScheme.tertiary
    val hintColor = LocalAppColors.current.onCameraPreview

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val boxSizePx = scanBoxSize.toPx()
            val left = (size.width - boxSizePx) / 2f
            val top = (size.height - boxSizePx) / 2f
            drawRect(color = scrimColor)
            drawRect(
                color = Color.Transparent,
                topLeft = Offset(left, top),
                size = Size(boxSizePx, boxSizePx),
                blendMode = BlendMode.Clear
            )
        }
        Box(
            modifier = Modifier
                .size(scanBoxSize)
                .align(Alignment.Center)
        ) {
            listOf(
                Alignment.TopStart,
                Alignment.TopEnd,
                Alignment.BottomStart,
                Alignment.BottomEnd
            ).forEach { align ->
                Box(
                    modifier = Modifier
                        .align(align)
                        .width(CornerLength)
                        .height(CornerThickness)
                        .background(cornerColor)
                )
                Box(
                    modifier = Modifier
                        .align(align)
                        .width(CornerThickness)
                        .height(CornerLength)
                        .background(cornerColor)
                )
            }
        }
        Text(
            text = stringResource(R.string.menu_item_scan_qrcode),
            color = hintColor,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = scanBoxSize / 2 + OverlayHintOffset)
        )
    }
}

@Composable
internal fun ScannerCameraPreview(
    session: Long,
    torchEnabled: Boolean,
    onAction: (ScannerAction) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val viewport = IntSize(constraints.maxWidth, constraints.maxHeight)
        if (viewport.width > 0 && viewport.height > 0) {
            val scanBoxSize = minOf(ScanBoxSize, maxWidth, maxHeight)
            ScannerCameraBinding(session, torchEnabled, viewport, scanBoxSize, onAction)
            ScannerOverlay(scanBoxSize)
        }
    }
}

@Composable
private fun ScannerCameraBinding(
    session: Long,
    torchEnabled: Boolean,
    viewport: IntSize,
    scanBoxSize: Dp,
    onAction: (ScannerAction) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val rotation = LocalView.current.display?.rotation ?: Surface.ROTATION_0
    val scanBoxPx = with(LocalDensity.current) { scanBoxSize.toPx() }
    val dispatch by rememberUpdatedState(onAction)
    val cameraControl = remember { MutableStateFlow<CameraControl?>(null) }
    var surfaceRequest by remember { mutableStateOf<SurfaceRequest?>(null) }

    LaunchedEffect(cameraControl, torchEnabled) {
        cameraControl.collect { control -> control?.enableTorch(torchEnabled) }
    }

    DisposableEffect(context, lifecycleOwner, session, viewport, rotation, scanBoxPx) {
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val analysisExecutor = Executors.newSingleThreadExecutor()
        val decoder = QrFrameDecoder()
        val widthFraction = scanBoxPx / viewport.width
        val heightFraction = scanBoxPx / viewport.height
        var foundResult = false
        var cameraProvider: ProcessCameraProvider? = null
        var cameraState: LiveData<CameraState>? = null
        var disposed = false
        val stateObserver = Observer<CameraState> { state ->
            val error = state.error
            if (!disposed && error != null && error.type == CameraState.ErrorType.CRITICAL) {
                LogUtil.e(AppConfig.TAG, "CameraX error ${error.code}")
                dispatch(ScannerAction.CameraFailed(session))
            }
        }

        val imageAnalysis = ImageAnalysis.Builder()
            .setTargetRotation(rotation)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            TargetSize(AnalysisWidth, AnalysisHeight),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        imageAnalysis.setAnalyzer(analysisExecutor) { image ->
            val text = try {
                if (foundResult) null else decoder.decode(image, widthFraction, heightFraction)
            } finally {
                image.close()
            }
            if (!text.isNullOrEmpty()) {
                foundResult = true
                mainExecutor.execute {
                    if (!disposed) dispatch(ScannerAction.Decoded(session, text))
                }
            }
        }

        val preview = CameraPreview.Builder().setTargetRotation(rotation).build().apply {
            setSurfaceProvider(mainExecutor) { request ->
                if (disposed) request.willNotProvideSurface() else surfaceRequest = request
            }
        }
        val useCases = UseCaseGroup.Builder()
            .setViewPort(
                ViewPort.Builder(Rational(viewport.width, viewport.height), rotation)
                    .setScaleType(ViewPort.FILL_CENTER)
                    .build()
            )
            .addUseCase(preview)
            .addUseCase(imageAnalysis)
            .build()

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener(
            {
                if (disposed) return@addListener
                try {
                    val provider = providerFuture.get()
                    cameraProvider = provider
                    val camera = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, useCases)
                    cameraControl.value = camera.cameraControl
                    dispatch(ScannerAction.CameraReady(session, camera.cameraInfo.hasFlashUnit()))
                    cameraState = camera.cameraInfo.cameraState.also { it.observe(lifecycleOwner, stateObserver) }
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "CameraX bind failed", e)
                    dispatch(ScannerAction.CameraFailed(session))
                }
            },
            mainExecutor
        )

        onDispose {
            disposed = true
            cameraState?.removeObserver(stateObserver)
            imageAnalysis.clearAnalyzer()
            runCatching { cameraProvider?.unbind(preview, imageAnalysis) }
                .onFailure { LogUtil.w(AppConfig.TAG, "Failed to unbind scanner camera", it) }
            analysisExecutor.shutdown()
            cameraControl.value = null
            surfaceRequest = null
        }
    }

    surfaceRequest?.let { request ->
        CameraXViewfinder(
            surfaceRequest = request,
            implementationMode = ImplementationMode.EXTERNAL,
            modifier = Modifier.fillMaxSize()
        )
    }
}

// ===== previews =====

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ScannerOverlayPreview() = AppTheme {
    ScannerOverlay(ScanBoxSize)
}
