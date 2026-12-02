package com.v2ray.ang.ui.scanner

import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import java.nio.ByteBuffer
import kotlin.math.roundToInt

private val QrDecodeHints = mapOf(
    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
    DecodeHintType.TRY_HARDER to true,
    DecodeHintType.CHARACTER_SET to "UTF-8"
)

internal data class QrFrameRegion(val left: Int, val top: Int, val width: Int, val height: Int) {
    fun scanRegion(widthFraction: Float, heightFraction: Float, rotationDegrees: Int): QrFrameRegion {
        val swapAxes = rotationDegrees == 90 || rotationDegrees == 270
        val scanWidth = (width * if (swapAxes) heightFraction else widthFraction).roundToInt().coerceIn(1, width)
        val scanHeight = (height * if (swapAxes) widthFraction else heightFraction).roundToInt().coerceIn(1, height)
        return QrFrameRegion(left + (width - scanWidth) / 2, top + (height - scanHeight) / 2, scanWidth, scanHeight)
    }
}

internal class QrFrameDecoder {
    private val reader = MultiFormatReader().apply { setHints(QrDecodeHints) }
    private var bytes = ByteArray(0)

    fun decode(imageProxy: ImageProxy, widthFraction: Float, heightFraction: Float): String? {
        val crop = imageProxy.cropRect
        if (crop.isEmpty) return null
        val region = QrFrameRegion(crop.left, crop.top, crop.width(), crop.height())
            .scanRegion(widthFraction, heightFraction, imageProxy.imageInfo.rotationDegrees)
        val yPlane = imageProxy.planes[0]
        return decode(yPlane.buffer, yPlane.rowStride, imageProxy.height, region)
    }

    fun decode(buffer: ByteBuffer, rowStride: Int, frameHeight: Int, region: QrFrameRegion): String? {
        val size = buffer.remaining()
        if (region.left < 0 || region.top < 0 || region.width <= 0 || region.height <= 0 ||
            region.left + region.width > rowStride || region.top + region.height > frameHeight ||
            (region.top + region.height - 1L) * rowStride + region.left + region.width > size
        ) return null
        if (bytes.size < size) bytes = ByteArray(size)
        buffer.duplicate().get(bytes, 0, size)
        val source = PlanarYUVLuminanceSource(
            bytes, rowStride, frameHeight, region.left, region.top, region.width, region.height, false
        )
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: ReaderException) {
            null
        }
    }
}
