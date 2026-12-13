package com.v2ray.ang.data.repository.logcat

import com.v2ray.ang.dto.LogcatEntry
import com.v2ray.ang.dto.LogcatRecord
import java.util.concurrent.atomic.AtomicLong

internal class LogcatRecordIds {
    private val sequence = AtomicLong()

    /** Match oldest occurrences first so newly appended identical logs get their own fresh IDs. */
    fun identify(entries: List<LogcatEntry>, previous: List<LogcatRecord>): List<LogcatRecord> {
        // An idle read needs neither an occurrence map nor a new projection for the Pager.
        if (entries.size == previous.size && entries.indices.all { entries[it].raw == previous[it].raw }) {
            return previous
        }
        if (entries.isEmpty()) return emptyList()
        val candidates = HashMap<String, ArrayDeque<LogcatRecord>>()
        previous.asReversed().forEach { record ->
            candidates.getOrPut(record.raw) { ArrayDeque() }.addLast(record)
        }
        return entries.asReversed().map { entry ->
            candidates[entry.raw]?.removeFirstOrNull() ?: LogcatRecord(sequence.incrementAndGet(), entry)
        }.asReversed()
    }
}
