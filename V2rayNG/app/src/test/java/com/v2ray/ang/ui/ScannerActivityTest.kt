package com.v2ray.ang.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.v2ray.ang.ui.scanner.QrFrameDecoder
import com.v2ray.ang.ui.scanner.QrFrameRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

class ScannerActivityTest {
    private val payload = "vless://00000000-0000-4000-8000-000000006007@example.com:443" +
        "?encryption=none&security=tls&type=tcp#issue-6007-gallery"
    private val width = 640
    private val height = 320
    private val rowStride = width + 32
    private val frame = QrFrameRegion(0, 0, width, height)

    @Test
    fun paddedCameraRowsDecodeQrCodeInsideScanBox() {
        val region = frame.scanRegion(widthFraction = 0.5f, heightFraction = 0.75f, rotationDegrees = 0)
        val buffer = qrFrame(left = 240)

        assertEquals(payload, QrFrameDecoder().decode(buffer, rowStride, height, region))
    }

    @Test
    fun ignoresQrCodeOutsideScanBox() {
        val region = frame.scanRegion(widthFraction = 0.5f, heightFraction = 0.75f, rotationDegrees = 0)
        val buffer = qrFrame(left = 0)
        val decoder = QrFrameDecoder()

        assertEquals(payload, decoder.decode(buffer, rowStride, height, frame))
        assertNull(decoder.decode(buffer, rowStride, height, region))
    }

    @Test
    fun scanBoxUsesRotatedAxesAndViewportOffset() {
        val viewport = QrFrameRegion(10, 20, 480, 240)

        assertEquals(
            QrFrameRegion(70, 80, 360, 120),
            viewport.scanRegion(widthFraction = 0.5f, heightFraction = 0.75f, rotationDegrees = 90)
        )
    }

    private fun qrFrame(left: Int): ByteBuffer {
        val qrSize = 160
        val qrCode = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, qrSize, qrSize)
        val bytes = ByteArray(rowStride * height) { 0xFF.toByte() }
        val top = (height - qrSize) / 2
        for (y in 0 until qrSize) {
            for (x in 0 until qrSize) {
                if (qrCode[x, y]) bytes[(top + y) * rowStride + left + x] = 0
            }
        }
        for (y in 0 until height) {
            for (x in width until rowStride) bytes[y * rowStride + x] = (x + y).toByte()
        }
        return ByteBuffer.wrap(bytes)
    }
}
