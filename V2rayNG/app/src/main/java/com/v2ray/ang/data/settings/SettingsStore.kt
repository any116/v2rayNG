package com.v2ray.ang.data.settings

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.AppDatabase
import com.v2ray.ang.data.dao.SettingsDao
import com.v2ray.ang.data.entities.SettingsEntry
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-process synchronous snapshot of scalar preferences.
 *
 * Reads are synchronous, non blocking and never touch the database; refresh() must have run
 * first. Queued writes overlay the last committed snapshot. Cross process consistency
 * is eventual: other processes catch up through the settings table invalidation. Paths that
 * need a strong guarantee (core startup) call refresh() explicitly as their first step.
 *
 * Callers that need the snapshot but cannot assume refresh() has already completed (UI startup
 * gate, first-time consumers) suspend on awaitReady() instead of racing the bootstrap coroutine
 * and reading defaults. awaitReady() is guaranteed to return: refresh() completes the signal in
 * a finally block, so a database failure degrades to coded defaults instead of hanging the UI.
 *
 * The DAO and the database are injected directly. An earlier version wrapped them in
 * Provider<...> to defer resolution past Application construction; that was based on the
 * mistaken belief that resolving the singleton would open the database file. It does not —
 * Room.databaseBuilder(...).build() is lazy, and AngApplication already resolves the same
 * @Singleton on the main thread anyway. Do not reintroduce the Provider here.
 */
@Singleton
class SettingsStore @Inject constructor(
    private val dao: SettingsDao,
    private val db: AppDatabase,
    @IoDispatcher private val io: CoroutineDispatcher,
) {

    private val snapshot = HashMap<String, String>()
    private val ready = AtomicBoolean(false)

    private val snapshotLock = Any()
    private val storageLock = Mutex()
    private val pending = mutableMapOf<String, PendingValue>()
    private val tails = mutableMapOf<String, Deferred<Unit>>()

    private class PendingValue(val value: String?, val owner: Deferred<Unit>)

    /** Completed by the first refresh(), success or failure; awaitReady() suspends on it. */
    private val readySignal = CompletableDeferred<Unit>()

    /** Owns fire and forget writes issued from non suspend call sites. */
    private val writeScope = CoroutineScope(SupervisorJob() + io)

    val isReady: Boolean get() = ready.get()

    /**
     * Suspends until the snapshot has been populated at least once.
     */
    suspend fun awaitReady() = readySignal.await()

    suspend fun refresh() {
        try {
            storageLock.withLock {
                val rows = dao.all()
                val fresh = HashMap<String, String>(rows.size)
                rows.forEach { row -> row.value?.let { fresh[row.key] = it } }
                synchronized(snapshotLock) {
                    snapshot.putAll(fresh)
                    snapshot.keys.retainAll(fresh.keys)
                    LogUtil.setLogLevel(snapshot[AppConfig.PREF_LOGLEVEL])
                }
            }
        } catch (t: Throwable) {
            LogUtil.e(AppConfig.TAG, "SettingsStore.refresh failed; running on coded defaults", t)
            throw t
        } finally {
            ready.set(true)
            readySignal.complete(Unit)
        }
    }

    /**
     * Keeps this process' snapshot aligned with writes made by any other process.
     */
    fun observe(scope: CoroutineScope): Job = scope.launch(io) {
        db.invalidationTracker.createFlow(TABLE, emitInitialState = true)
            .conflate()
            .collect {
                try {
                    refresh()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // refresh() already logged the failure; retry on the next invalidation.
                }
            }
    }

    /**
     * Writes the coded defaults for keys that are absent or blank.
     */
    suspend fun seedDefaults() {
        val missing = SettingsDefaults.ENTRIES.filter { read(it.key).isNullOrBlank() }
        if (missing.isEmpty()) return
        putAll(missing.map { SettingsEntry(it.key, it.value, it.kind) })
    }

    private fun read(key: String): String? {
        if (!ready.get()) {
            LogUtil.w(AppConfig.TAG, "SettingsStore read before refresh(): $key")
            return null
        }
        return synchronized(snapshotLock) {
            val queued = pending[key]
            if (queued != null) queued.value else snapshot[key]
        }
    }

    // ---- Synchronous reads from the in-process Room snapshot ----

    fun contains(key: String): Boolean = read(key) != null

    fun bool(key: String, default: Boolean = false): Boolean =
        read(key)?.toBooleanStrictOrNull() ?: default

    fun string(key: String, default: String? = null): String? = read(key) ?: default

    fun int(key: String, default: Int = 0): Int = read(key)?.toIntOrNull() ?: default

    fun long(key: String, default: Long = 0L): Long = read(key)?.toLongOrNull() ?: default

    fun float(key: String, default: Float = 0f): Float = read(key)?.toFloatOrNull() ?: default

    fun stringSet(key: String, default: Set<String> = emptySet()): Set<String> {
        val raw = read(key) ?: return default
        return JsonUtil.fromJsonSafe(raw, Array<String>::class.java)?.toSet() ?: default
    }

    /** Bypasses the eventually consistent snapshot for cross-process runtime values. */
    internal suspend fun readCommittedInt(key: String): Int? = dao.value(key)?.toIntOrNull()

    // ---- Suspend writes ----

    suspend fun putBool(key: String, value: Boolean) = put(key, value.toString(), KIND_BOOL)

    suspend fun putString(key: String, value: String?) = put(key, value, KIND_STRING)

    suspend fun putInt(key: String, value: Int) = put(key, value.toString(), KIND_INT)

    suspend fun putLong(key: String, value: Long) = put(key, value.toString(), KIND_LONG)

    suspend fun putFloat(key: String, value: Float) = put(key, value.toString(), KIND_FLOAT)

    suspend fun putStringSet(key: String, value: Set<String>?) =
        put(key, value?.let { JsonUtil.toJson(it.toList()) }, KIND_SET)

    private suspend fun put(key: String, value: String?, kind: String) {
        enqueue(listOf(SettingsEntry(key, value, kind)), optimistic = false).await()
    }

    internal suspend fun putAll(entries: List<SettingsEntry>) {
        if (entries.isNotEmpty()) enqueue(entries.toList(), optimistic = false).await()
    }

    internal fun enqueueBoolWrite(key: String, value: Boolean): Deferred<Unit> =
        enqueue(listOf(SettingsEntry(key, value.toString(), KIND_BOOL)), optimistic = true)

    fun writeAsync(key: String, value: String?, kind: String): Job =
        enqueue(listOf(SettingsEntry(key, value, kind)), optimistic = true)

    internal fun writeAllAsync(entries: List<SettingsEntry>): Job =
        enqueue(entries.toList(), optimistic = true)

    private fun enqueue(entries: List<SettingsEntry>, optimistic: Boolean): Deferred<Unit> {
        val keys = entries.map { it.key }.distinct()
        val job = synchronized(snapshotLock) {
            val previous = keys.mapNotNull { tails[it] }.distinct()
            val task = writeScope.async(start = CoroutineStart.LAZY) {
                try {
                    previous.forEach { it.join() }
                    storageLock.withLock {
                        val single = entries.singleOrNull()
                        when {
                            single == null -> dao.upsertAll(entries)
                            single.value == null -> dao.delete(single.key)
                            else -> dao.upsert(single)
                        }
                        synchronized(snapshotLock) {
                            entries.forEach { patch(it.key, it.value) }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Failed to persist settings", e)
                    throw e
                }
            }
            keys.forEach { tails[it] = task }
            if (optimistic) entries.forEach { pending[it.key] = PendingValue(it.value, task) }
            task.invokeOnCompletion {
                synchronized(snapshotLock) {
                    for (key in keys) {
                        if (tails[key] === task) tails.remove(key)
                        if (pending[key]?.owner === task) pending.remove(key)
                    }
                }
            }
            task
        }
        job.start()
        return job
    }

    fun setBoolAsync(key: String, value: Boolean) = writeAsync(key, value.toString(), KIND_BOOL)

    fun setStringAsync(key: String, value: String?) = writeAsync(key, value, KIND_STRING)

    fun setIntAsync(key: String, value: Int) = writeAsync(key, value.toString(), KIND_INT)

    fun setLongAsync(key: String, value: Long) = writeAsync(key, value.toString(), KIND_LONG)

    internal suspend fun refreshSelection() = withContext(io) {
        storageLock.withLock {
            val selected = dao.value(KEY_SELECTED_SERVER)
            synchronized(snapshotLock) { patch(KEY_SELECTED_SERVER, selected) }
        }
    }

    private fun patch(key: String, value: String?) {
        if (value == null) snapshot.remove(key) else snapshot[key] = value
        if (key == AppConfig.PREF_LOGLEVEL) LogUtil.setLogLevel(value)
    }

    companion object {
        const val TABLE = "settings"
        const val KIND_BOOL = "b"
        const val KIND_STRING = "s"
        const val KIND_INT = "i"
        const val KIND_LONG = "l"
        const val KIND_FLOAT = "f"
        const val KIND_SET = "set"

        const val KEY_SELECTED_SERVER = "SELECTED_SERVER"
        const val KEY_WEBDAV_CONFIG = "WEBDAV_CONFIG"
    }
}
