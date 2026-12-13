package com.v2ray.ang.data.repository.logcat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LogcatBufferTest {

    private val now = 1_800_000_000_000L

    @Test
    fun clearWatermarkSurvivesReopeningAndExcludesTheBoundary() {
        val clearedAt = logcatClearedAt((now - 100).toString(), now)
        val buffer = LogcatBuffer()
        buffer.add(line(now - 101, "old"))
        buffer.add(line(now - 100, "boundary"))
        buffer.add(line(now - 99, "new"))

        assertEquals(listOf(line(now - 99, "new")), buffer.rawSnapshot(now, clearedAt))
    }

    @Test
    fun legacyClearWatermarkUsesTheCurrentYearAndHandlesNewYear() {
        val zone = ZoneId.systemDefault()
        val january = ZonedDateTime.of(2026, 1, 1, 0, 0, 1, 0, zone).toInstant().toEpochMilli()
        val december = ZonedDateTime.of(2025, 12, 31, 23, 59, 59, 999_000_000, zone)
            .toInstant().toEpochMilli()

        assertEquals(december, logcatClearedAt("12-31 23:59:59.999", january))
        assertEquals(january, logcatClearedAt("01-01 00:00:01.000", january))
        assertEquals(january + 1, logcatClearedAt("01-01 00:00:01.001", january))
    }

    @Test
    fun malformedWatermarksDoNotDisableRetention() {
        listOf(null, "", "-1", "not a date", "02-30 12:00:00.000", "999999999999999999999").forEach {
            assertEquals(0L, logcatClearedAt(it, now))
        }
    }

    @Test
    fun clockRollbackDoesNotMakeClearedLogsReadableOrCopyable() {
        val previousClear = now + 5_000
        val stored = previousClear.toString()
        val clearedAt = logcatClearedAt(stored, now)
        val old = line(now - 1, "cleared before rollback")
        val boundary = line(previousClear, "clear boundary")
        val new = line(previousClear + 1, "after clock recovered")
        val buffer = LogcatBuffer()
        listOf(old, boundary, new).forEach(buffer::add)

        assertEquals(previousClear, clearedAt)
        assertTrue(buffer.rawSnapshot(now, clearedAt).isEmpty())
        assertFalse(logcatLineInWindow(old, now, clearedAt))
        assertEquals(listOf(new), buffer.rawSnapshot(previousClear + 1, clearedAt))
    }

    @Test
    fun aFarFutureWatermarkDoesNotOverflowTheRetentionWindow() {
        val buffer = LogcatBuffer()
        buffer.add(line(now, "must remain excluded"))

        assertTrue(buffer.rawSnapshot(now, Long.MAX_VALUE).isEmpty())
    }

    @Test
    fun idleErrorsExpireWithoutNewLogs() {
        val buffer = LogcatBuffer()
        buffer.add(line(now, "error"))

        assertEquals(listOf(line(now, "error")), buffer.rawSnapshot(now, 0))
        assertTrue(buffer.rawSnapshot(now + LOGCAT_RETENTION_MS, 0).isEmpty())
    }

    @Test
    fun ignoresDividersDiagnosticsExpiredAndFutureEntries() {
        val buffer = LogcatBuffer()
        buffer.add("--------- beginning of main")
        buffer.add("logcat: Permission denied")
        buffer.add(line(now - LOGCAT_RETENTION_MS, "expired"))
        buffer.add(line(now + 1, "future"))
        buffer.add(line(now - 1, "stack frame"))

        assertEquals(listOf(line(now - 1, "stack frame")), buffer.rawSnapshot(now, 0))
    }

    @Test
    fun boundsLinesAndReturnsNewestFirstWithoutDeduplicatingErrors() {
        val buffer = LogcatBuffer(maxLines = 2)
        buffer.add(line(now - 1, "older"))
        repeat(2) { buffer.add(line(now, "same error")) }

        assertEquals(List(2) { line(now, "same error") }, buffer.rawSnapshot(now, 0))
    }

    @Test
    fun boundsUtf8BytesAndKeepsTheNewestEntries() {
        val first = line(now - 1, "错误")
        val second = line(now, "错误")
        val buffer = LogcatBuffer(maxBytes = second.toByteArray(Charsets.UTF_8).size)
        buffer.add(first)
        buffer.add(second)

        assertEquals(listOf(second), buffer.rawSnapshot(now, 0))
    }

    @Test
    fun oversizedEntryDoesNotEvictValidLogs() {
        val small = line(now, "ok")
        val buffer = LogcatBuffer(maxBytes = small.toByteArray(Charsets.UTF_8).size)
        buffer.add(small)
        buffer.add(line(now, "x".repeat(1000)))

        assertEquals(listOf(small), buffer.rawSnapshot(now, 0))
    }

    @Test
    fun parsesEpochFractionsAndRejectsInvalidHeaders() {
        assertEquals(now + 123, logcatTimestamp("  1800000000.123456 E/GoLog   ( 1234): error"))
        assertEquals(null, logcatTimestamp("1800000000.123 not a log record"))
    }

    @Test
    fun retainingBoundedRecordsReusesAnUnchangedSnapshotAndPreservesDuplicateIds() {
        val buffer = LogcatBuffer()
        buffer.add(line(now - 1, "older"))
        repeat(2) { buffer.add(line(now, "same error")) }
        val records = LogcatRecordIds().identify(buffer.snapshot(now, 0), emptyList())

        assertSame(records, retainLogcatRecords(records, now, 0))
        assertEquals(records.take(2), retainLogcatRecords(records, now, now - 1))
        assertTrue(retainLogcatRecords(records, now, now).isEmpty())
        assertTrue(retainLogcatRecords(records, now - 2, 0).isEmpty())
        assertTrue(retainLogcatRecords(records, now + LOGCAT_RETENTION_MS, 0).isEmpty())
    }

    private fun LogcatBuffer.rawSnapshot(now: Long, clearedAt: Long): List<String> =
        snapshot(now, clearedAt).map { it.raw }

    private fun line(at: Long, message: String): String =
        "${at / 1000}.${(at % 1000).toString().padStart(3, '0')} E/GoLog   ( 1234): $message"
}
