package com.v2ray.ang.receiver

import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.data.StorageBootstrap
import com.v2ray.ang.enums.platform.WidgetRunState
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.handler.WidgetStateManager
import com.v2ray.ang.helper.ServiceStartFeedback
import com.v2ray.ang.ui.ExternalEntry
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.ui.widget.SwitchWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the historical component name and provider metadata so widgets already placed on the home
 * screen survive the move to Glance.
 *
 * Declared in `:bg` because WorkManager runs there: Glance resolves a running session from process
 * memory, so the receiver and the session worker must share a process.
 */
class WidgetProvider : GlanceAppWidgetReceiver() {

    override val glanceAppWidget: GlanceAppWidget = SwitchWidget()

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            AppConfig.BROADCAST_ACTION_WIDGET_CLICK -> handleAsync(context) {
                toggleMutex.withLock { toggle(context) }
            }

            AppConfig.BROADCAST_ACTION_ACTIVITY -> {
                val key = intent.getIntExtra("key", 0)
                if (WidgetStateManager.fromServiceMessage(key) == null) return
                stateMessageJob = handleAsync(context, predecessor = stateMessageJob) {
                    WidgetStateManager.publishFromService(key)
                }
            }

            else -> super.onReceive(context, intent)
        }
    }

    /**
     * A click records a request and forwards it; it never claims the switch already flipped.
     * The daemon is asked first so a stale snapshot cannot send a stop command to a dead core,
     * and a pending command is dropped instead of enqueued twice.
     */
    private suspend fun toggle(context: Context) {
        when (val state = WidgetStateManager.reconcile(context)) {
            WidgetRunState.RUNNING -> {
                WidgetStateManager.publish(WidgetRunState.STOPPING)
                LauncherManager.stopService(context)
            }

            WidgetRunState.STARTING, WidgetRunState.STOPPING -> {
                LogUtil.i(AppConfig.TAG, "Widget: ignoring click, $state already requested")
            }

            else -> start(context)
        }
    }

    private suspend fun start(context: Context) {
        // :bg can be cold (a widget click after reboot): the run mode and the permission
        // decision must come from a settled snapshot, not from coded defaults.
        // A failed attempt is retried once; only a settled Ready lets the click through.
        StorageBootstrap.retry()
        if (!StorageBootstrap.awaitReadyOrNull()) {
            LogUtil.w(AppConfig.TAG, "Widget: storage not ready; start skipped")
            WidgetStateManager.publish(WidgetRunState.STOPPED)
            return
        }
        if (requiresVpnPermission(context)) {
            // The system consent dialog needs a visible Activity; a receiver cannot show one.
            WidgetStateManager.publish(WidgetRunState.PERMISSION_REQUIRED)
            context.startActivity(
                ExternalEntry.Main.toIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }

        WidgetStateManager.publish(WidgetRunState.STARTING)
        val result = LauncherManager.startServiceWhenReady(context)
        ServiceStartFeedback.show(context, result)
        if (!result.accepted) {
            WidgetStateManager.publish(WidgetRunState.STOPPED)
        }
    }

    private fun requiresVpnPermission(context: Context): Boolean {
        if (SettingsManager.isRootMode() || !SettingsManager.isVpnMode()) return false
        return runCatching { VpnService.prepare(context) != null }.getOrDefault(false)
    }

    private fun handleAsync(context: Context, predecessor: Job? = null, block: suspend () -> Unit): Job {
        // goAsync() hands out the single PendingResult, so super.onReceive must not run as well.
        val pendingResult = goAsync()
        return scope.launch {
            try {
                predecessor?.join()
                StorageBootstrap.retry()
                if (!StorageBootstrap.awaitReadyOrNull()) {
                    LogUtil.w(AppConfig.TAG, "Widget: storage not ready; broadcast skipped")
                    return@launch
                }
                block()
                glanceAppWidget.updateAll(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Widget: failed to handle broadcast", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        // onReceive owns this chain across receiver instances; worker lock acquisition is not FIFO delivery.
        private var stateMessageJob: Job? = null
        private val toggleMutex = Mutex()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
