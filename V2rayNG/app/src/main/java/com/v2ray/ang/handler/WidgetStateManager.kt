package com.v2ray.ang.handler

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.settings.Prefs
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

    private val flow by lazy { MutableStateFlow(restore()) }

    val state: StateFlow<WidgetRunState> get() = flow.asStateFlow()

    /**
     * Both writes are asynchronous but patch the snapshot first, so the synchronous reads in
     * restore() and stateAt() are correct immediately after this returns.
     */
    fun publish(state: WidgetRunState) {
        Prefs.setString(AppConfig.CACHE_WIDGET_STATE, state.name)
        Prefs.setLong(AppConfig.CACHE_WIDGET_STATE_AT, System.currentTimeMillis())
        flow.value = state
    }

    /** Translates a service broadcast, or null when it says nothing about the switch. */
    fun fromServiceMessage(key: Int): WidgetRunState? = when (key) {
        AppConfig.MSG_STATE_RUNNING, AppConfig.MSG_STATE_START_SUCCESS -> WidgetRunState.RUNNING
        AppConfig.MSG_STATE_NOT_RUNNING, AppConfig.MSG_STATE_STOP_SUCCESS -> WidgetRunState.STOPPED
        AppConfig.MSG_STATE_START_FAILURE -> WidgetRunState.FAILED
        else -> null
    }

    /**
     * Asks the daemon for the real state instead of trusting a snapshot another process wrote.
     *
     * A fresh pending command is kept as is, so a click is not reported as stopped while the core
     * is still starting. An unanswered query keeps the last known state rather than inventing one.
     */
    suspend fun reconcile(context: Context): WidgetRunState {
        if (isPendingFresh()) return flow.value

        val known = flow.value
        return when (val running = withTimeoutOrNull(QUERY_TIMEOUT_MS) { queryDaemon(context) }) {
            null -> known
            true -> WidgetRunState.RUNNING
            false -> if (known == WidgetRunState.FAILED) known else WidgetRunState.STOPPED
        }.also { publish(it) }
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

    private fun stateAt(): Long = Prefs.long(AppConfig.CACHE_WIDGET_STATE_AT, 0L)
}
