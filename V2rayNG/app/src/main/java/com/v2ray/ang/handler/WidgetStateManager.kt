package com.v2ray.ang.handler

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.StorageBootstrap
import com.v2ray.ang.data.entities.SettingsEntry
import com.v2ray.ang.data.settings.Prefs
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.enums.platform.WidgetRunState
import com.v2ray.ang.helper.MessageHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Switch state for the home screen widget. */
object WidgetStateManager {

    /** A command that is never answered must not block the switch forever. */
    private const val PENDING_TIMEOUT_MS = 20_000L
    private const val QUERY_TIMEOUT_MS = 2_000L

    private val stateLock = Any()
    private var revision = 0L
    private var publishedAt: Long? = null
    private val flow by lazy { MutableStateFlow(restore()) }

    val state: StateFlow<WidgetRunState> get() = flow.asStateFlow()

    /**
     * Persist the state and its timestamp together, overlaying both in the local snapshot first.
     */
    fun publish(state: WidgetRunState): Unit = synchronized(stateLock) {
        revision++
        val now = System.currentTimeMillis()
        Prefs.setAll(
            listOf(
                SettingsEntry(AppConfig.CACHE_WIDGET_STATE, state.name, SettingsStore.KIND_STRING),
                SettingsEntry(AppConfig.CACHE_WIDGET_STATE_AT, now.toString(), SettingsStore.KIND_LONG)
            )
        )
        publishedAt = now
        flow.value = state
    }

    /** Translates a service broadcast, or null when it says nothing about the switch. */
    fun fromServiceMessage(key: Int): WidgetRunState? = when (key) {
        AppConfig.MSG_STATE_RUNNING, AppConfig.MSG_STATE_START_SUCCESS -> WidgetRunState.RUNNING
        AppConfig.MSG_STATE_NOT_RUNNING, AppConfig.MSG_STATE_STOP_SUCCESS -> WidgetRunState.STOPPED
        AppConfig.MSG_STATE_START_FAILURE -> WidgetRunState.FAILED
        else -> null
    }

    fun publishFromService(key: Int): Unit = synchronized(stateLock) {
        if ((key == AppConfig.MSG_STATE_RUNNING || key == AppConfig.MSG_STATE_NOT_RUNNING)
            && isPendingFresh()
        ) return@synchronized
        val state = fromServiceMessage(key) ?: return@synchronized
        publish(state)
    }

    /**
     * Asks the daemon for the real state instead of trusting a snapshot another process wrote.
     *
     * A fresh pending command is kept as is, so a click is not reported as stopped while the core
     * is still starting. An unanswered query keeps the last known state rather than inventing one.
     */
    suspend fun reconcile(context: Context): WidgetRunState {
        StorageBootstrap.retry()
        if (!StorageBootstrap.awaitReadyOrNull()) return flow.value
        val (generation, known) = synchronized(stateLock) {
            if (isPendingFresh()) return flow.value
            revision to flow.value
        }
        val running = withTimeoutOrNull(QUERY_TIMEOUT_MS) { queryDaemon(context) }
        return synchronized(stateLock) {
            if (revision != generation) return@synchronized flow.value
            val resolved = when (running) {
                null -> if (known.isPending) WidgetRunState.UNKNOWN else known
                true -> WidgetRunState.RUNNING
                false -> if (known == WidgetRunState.FAILED) known else WidgetRunState.STOPPED
            }
            publish(resolved)
            resolved
        }
    }

    /**
     * The ordered result is the only cross-process answer available without loading the core:
     * the daemon acknowledges the registration, an absent daemon leaves the initial canceled code.
     */
    private suspend fun queryDaemon(context: Context): Boolean =
        suspendCancellableCoroutine { continuation ->
            MessageHelper.sendMsg2ServiceForResult(
                context,
                AppConfig.MSG_REGISTER_CLIENT,
                ""
            ) { handled ->
                if (continuation.isActive) continuation.resume(handled)
            }
        }

    private fun isPendingFresh(): Boolean = flow.value.isPending && isAgeFresh()

    /** A pending snapshot older than [PENDING_TIMEOUT_MS] lost its answer; treat it as unknown. */
    private fun isAgeFresh(): Boolean = (System.currentTimeMillis() - stateAt()) in 0..PENDING_TIMEOUT_MS

    private fun restore(): WidgetRunState {
        val stored = WidgetRunState.from(Prefs.string(AppConfig.CACHE_WIDGET_STATE))
        return if (stored.isPending && !isAgeFresh()) WidgetRunState.UNKNOWN else stored
    }

    private fun stateAt(): Long = publishedAt ?: Prefs.long(AppConfig.CACHE_WIDGET_STATE_AT, 0L)
}
