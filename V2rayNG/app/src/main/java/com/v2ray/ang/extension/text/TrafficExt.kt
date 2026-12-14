package com.v2ray.ang.extension.text

import java.util.Locale

private const val UNIT_THRESHOLD = 1000L
private const val BYTES_PER_UNIT = 1024.0
private val trafficUnits = listOf("B", "KB", "MB", "GB", "TB", "PB")

internal fun Long.toSpeedString(): String = toTrafficString() + "/s"

internal fun Long.toTrafficString(): String {
    var size = toDouble()
    var unitIndex = 0
    while (size >= UNIT_THRESHOLD && unitIndex < trafficUnits.lastIndex) {
        size /= BYTES_PER_UNIT
        unitIndex++
    }
    return String.format(Locale.getDefault(), "%.1f %s", size, trafficUnits[unitIndex])
}
