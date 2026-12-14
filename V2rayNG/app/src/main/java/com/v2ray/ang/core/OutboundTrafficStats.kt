package com.v2ray.ang.core

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.core.OutboundTrafficStat
import java.net.URLDecoder

private const val ENCODED_STATS_PREFIX = ";v2;"
private val counterSuffix = Regex(",(${AppConfig.UPLINK}|${AppConfig.DOWNLINK}),([0-9]+);")

internal fun parseOutboundTrafficStats(raw: String): List<OutboundTrafficStat> = buildList {
    val encoded = raw.startsWith(ENCODED_STATS_PREFIX)
    var start = if (encoded) ENCODED_STATS_PREFIX.length else 0
    for (match in counterSuffix.findAll(raw, start)) {
        val tag = raw.substring(start, match.range.first)
        start = match.range.last + 1
        val value = match.groupValues[2].toLongOrNull() ?: continue
        val decoded = try {
            if (encoded) URLDecoder.decode(tag, "UTF-8") else tag
        } catch (_: IllegalArgumentException) {
            continue
        }
        add(OutboundTrafficStat(decoded, match.groupValues[1], value))
    }
}
