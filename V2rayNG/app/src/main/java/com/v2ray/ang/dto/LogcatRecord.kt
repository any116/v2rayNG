package com.v2ray.ang.dto

import androidx.compose.runtime.Immutable

/** Parsed when the logd snapshot is bounded so later retention checks need not decode the raw line again. */
@Immutable
@ConsistentCopyVisibility
data class LogcatEntry internal constructor(
    val raw: String,
    val timestampMillis: Long,
    internal val utf8Bytes: Int
)

/** Identity is assigned before filtering, so a record keeps its key across searches and refreshes. */
@Immutable
data class LogcatRecord(
    val id: Long,
    val entry: LogcatEntry
) {
    val raw: String get() = entry.raw
}
