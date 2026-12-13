package com.v2ray.ang.data.repository.logcat

import com.v2ray.ang.dto.LogcatEntry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class LogcatRecordIdsTest {

    @Test
    fun unchangedNewestFirstEntriesReuseTheWholeSnapshot() {
        val ids = LogcatRecordIds()
        val before = ids.identify(entries("error", "error", "connected"), emptyList())

        assertSame(before, ids.identify(entries("error", "error", "connected"), before))
    }

    @Test
    fun prependingLogsKeepsExistingIdsAndDistinguishesIdenticalRows() {
        val ids = LogcatRecordIds()
        val before = ids.identify(entries("error", "error", "connected"), emptyList())
        val after = ids.identify(entries("new", "error", "error", "connected"), before)

        assertEquals(before, after.drop(1))
        assertEquals(after.size, after.map { it.id }.toSet().size)
    }

    @Test
    fun anotherIdenticalErrorGetsANewIdWithoutRenamingOlderOccurrences() {
        val ids = LogcatRecordIds()
        val before = ids.identify(entries("error", "error"), emptyList())
        val after = ids.identify(entries("error", "error", "error"), before)

        assertEquals(before, after.drop(1))
        assertNotEquals(before.first().id, after.first().id)
    }

    @Test
    fun evictingOlderLogsDoesNotRenumberSurvivorsOrReuseClearedIds() {
        val ids = LogcatRecordIds()
        val before = ids.identify(entries("new", "older"), emptyList())
        val retained = ids.identify(entries("new"), before)
        val reopened = ids.identify(entries("new"), emptyList())

        assertEquals(before.take(1), retained)
        assertNotEquals(before.first().id, reopened.first().id)
    }

    private fun entries(vararg lines: String): List<LogcatEntry> =
        lines.map { LogcatEntry(it, 1_800_000_000_000L, it.length) }
}
