package com.v2ray.ang.data.repository.logcat

import android.app.Application
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.StorageBootstrap
import com.v2ray.ang.data.repository.BaseRepository
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.LogcatEntry
import com.v2ray.ang.dto.LogcatRecord
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

enum class LogcatCopyResult { Copied, Empty, Failed }

@Singleton
open class LogcatRepository @Inject constructor(
    private val app: Application,
    private val settings: SettingsStore,
    @IoDispatcher io: CoroutineDispatcher
) : BaseRepository(io) {

    private val bufferLock = Mutex()
    private val recordIds = LogcatRecordIds()
    private val exports by lazy { LogcatExports(app.cacheDir) }

    // A late SettingsStore refresh must not replace a watermark that this process already committed.
    @Volatile
    private var lastPersistedClearAt = 0L

    open fun createPager(): LogcatPager = LogcatPager()

    /** Match a fresh logd snapshot to prior records without IO or retained log history. */
    open fun identify(entries: List<LogcatEntry>, previous: List<LogcatRecord>): List<LogcatRecord> =
        recordIds.identify(entries, previous)

    open suspend fun read(): List<LogcatEntry> = withIO {
        StorageBootstrap.awaitReady()
        bufferLock.withLock {
            exports.prune(System.currentTimeMillis())
            val buffer = try {
                readLogcatProcess(logcatReadCommand(AppConfig.TAG))
            } catch (e: TimeoutCancellationException) {
                throw IOException("Timed out reading logcat", e)
            }
            val now = System.currentTimeMillis()
            buffer.snapshot(now, baseline(now))
        }
    }

    /** The persisted watermark is authoritative; clearing never needs logd privileges. */
    open suspend fun clear(): Boolean = withIO {
        StorageBootstrap.awaitReady()
        bufferLock.withLock {
            withContext(NonCancellable) {
                val now = System.currentTimeMillis()
                val watermark = maxOf(now, baseline(now))
                settings.putLong(AppConfig.CACHE_LOGCAT_CLEARED_AT, watermark)
                lastPersistedClearAt = watermark
                exports.clear()
            }
            true
        }
    }

    /** A long press supplies raw text rather than a buffered record. */
    open suspend fun copyLine(raw: String): LogcatCopyResult = copyValidText {
        val now = System.currentTimeMillis()
        raw.takeIf { logcatLineInWindow(it, now, baseline(now)) }
    }

    /** Copy the complete filtered snapshot, including pages not loaded by the UI. */
    open suspend fun copyRecords(records: List<LogcatRecord>): LogcatCopyResult = copyValidText {
        val retained = retainRecords(records)
        if (retained.isEmpty()) null else retained.joinToString("\n") { it.raw }
    }

    /** Revalidate expiry and the clear watermark of records from an already bounded read. */
    open fun retainRecords(records: List<LogcatRecord>): List<LogcatRecord> {
        val now = System.currentTimeMillis()
        return retainLogcatRecords(records, now, baseline(now))
    }

    open suspend fun writeShareFile(records: List<LogcatRecord>): String? = runIO(null) {
        bufferLock.withLock {
            val retained = retainRecords(records)
            if (retained.isEmpty()) return@withLock null
            exports.write(retained.map { it.raw }, System.currentTimeMillis()).absolutePath
        }
    }

    /** Keep validation and the clipboard side effect on the same side of any clear. */
    private suspend fun copyValidText(text: () -> String?): LogcatCopyResult = withIO {
        StorageBootstrap.awaitReady()
        bufferLock.withLock {
            val content = text() ?: return@withLock LogcatCopyResult.Empty
            if (Utils.trySetClipboard(app, content)) LogcatCopyResult.Copied else LogcatCopyResult.Failed
        }
    }

    private fun baseline(now: Long): Long = maxOf(
        lastPersistedClearAt,
        logcatClearedAt(settings.string(AppConfig.CACHE_LOGCAT_CLEARED_AT), now)
    )
}
