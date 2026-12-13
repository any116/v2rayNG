package com.v2ray.ang.data.repository.logcat

import com.v2ray.ang.dto.LogcatEntry
import com.v2ray.ang.dto.LogcatRecord
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

internal const val LOGCAT_RETENTION_MS = 6 * 60 * 60 * 1000L
internal const val LOGCAT_MAX_LINES = 2000
internal const val LOGCAT_MAX_BYTES = 1024 * 1024

private val epochHeader = Regex("""^\s*(\d{1,12})\.(\d{3,9})\s+[VDIWEFAS]/.*?\(\s*\d+\):""")
private val legacyStamp = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS", Locale.US)
    .withResolverStyle(ResolverStyle.STRICT)

internal fun logcatTimestamp(raw: String): Long? {
    val match = epochHeader.find(raw) ?: return null
    val seconds = match.groupValues[1].toLongOrNull() ?: return null
    val millis = match.groupValues[2].take(3).toLong()
    return seconds * 1000 + millis
}

internal fun logcatClearedAt(value: String?, now: Long): Long {
    if (value == null) return 0
    // A wall-clock rollback must not reopen logs that were already cleared.
    value.toLongOrNull()?.let { return it.coerceAtLeast(0L) }
    val zone = ZoneId.systemDefault()
    val year = Instant.ofEpochMilli(now).atZone(zone).year
    for (candidate in year downTo year - 1) {
        try {
            val parsed = LocalDateTime.parse("$candidate-$value", legacyStamp)
                .atZone(zone).toInstant().toEpochMilli()
            if (parsed <= now + 1) return parsed.coerceAtLeast(0)
        } catch (_: DateTimeParseException) {
            continue
        }
    }
    return 0
}

internal class LogcatBuffer(
    private val maxLines: Int = LOGCAT_MAX_LINES,
    private val maxBytes: Int = LOGCAT_MAX_BYTES
) {
    private val entries = ArrayDeque<LogcatEntry>()
    private var bytes = 0

    fun add(raw: String) {
        val timestamp = logcatTimestamp(raw) ?: return
        val size = raw.toByteArray(Charsets.UTF_8).size
        if (size > maxBytes) return
        entries.addLast(LogcatEntry(raw, timestamp, size))
        bytes += size
        while (entries.size > maxLines || bytes > maxBytes) {
            bytes -= entries.removeFirst().utf8Bytes
        }
    }

    fun snapshot(now: Long, clearedAt: Long): List<LogcatEntry> {
        val window = logcatWindow(now, clearedAt)
        return entries.asReversed().filter { it.timestampMillis in window }
    }
}

private fun logcatWindow(now: Long, clearedAt: Long): LongRange {
    val cutoff = maxOf(now - LOGCAT_RETENTION_MS, clearedAt)
    return if (cutoff < now) (cutoff + 1)..now else LongRange.EMPTY
}

internal fun logcatLineInWindow(raw: String, now: Long, clearedAt: Long): Boolean =
    raw.length <= LOGCAT_MAX_LINE_CHARS && logcatTimestamp(raw)?.let { it in logcatWindow(now, clearedAt) } == true

/** A subset of a bounded snapshot already fits the line and byte limits. Only its time window can change. */
internal fun retainLogcatRecords(records: List<LogcatRecord>, now: Long, clearedAt: Long): List<LogcatRecord> {
    val window = logcatWindow(now, clearedAt)
    if (records.all { it.entry.timestampMillis in window }) return records
    return records.filter { it.entry.timestampMillis in window }
}
