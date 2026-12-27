package com.v2ray.ang.core

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Looper
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.contracts.ServiceStartNotice
import com.v2ray.ang.contracts.ServiceStartResult
import com.v2ray.ang.data.StorageBootstrap
import com.v2ray.ang.data.settings.Prefs
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.service.CoreProxyOnlyService
import com.v2ray.ang.service.CoreRootService
import com.v2ray.ang.service.CoreVpnService
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

object LauncherManager {

    /** Guid requested for adoption at startup; persisted by the service, not by the receiver. */
    const val EXTRA_SELECTED_GUID = "launcher_selected_guid"
    private const val EXTRA_SHORTCUT_START_GENERATION = "launcher_shortcut_start_generation"

    private val shortcutStartGeneration = MutableStateFlow(System.nanoTime())

    /** Owns the deferred starts issued from callbacks that cannot suspend. */
    private val readyScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun startServiceFromToggle(context: Context): ServiceStartResult =
        startContextService(context, null)

    fun startService(context: Context, guid: String? = null): ServiceStartResult {
        LogUtil.i(AppConfig.TAG, "LauncherManager: startService from ${context::class.java.simpleName}")
        return startContextService(context, guid)
    }

    /**
     * Storage-aware start for cold entries (receivers, tile, shortcuts). Reads the mode
     * preferences only after this process' storage bootstrap settled; a failed bootstrap is
     * retried once before waiting.
     */
    suspend fun startServiceWhenReady(context: Context, guid: String? = null): ServiceStartResult {
        if (!StorageBootstrap.isReady) {
            StorageBootstrap.retry()
            if (!StorageBootstrap.awaitReadyOrNull()) {
                LogUtil.w(AppConfig.TAG, "LauncherManager: storage not ready; service start skipped")
                return ServiceStartResult.Skipped
            }
        }
        return withContext(Dispatchers.Main.immediate) {
            LogUtil.i(AppConfig.TAG, "LauncherManager: startServiceWhenReady from ${context::class.java.simpleName}")
            startContextService(context, guid)
        }
    }

    /**
     * For callbacks that cannot suspend. The caller receives the typed outcome on the main
     * thread so platform or UI feedback stays outside this service launcher.
     */
    fun startServiceWhenReadyAsync(
        context: Context,
        guid: String? = null,
        onResult: (ServiceStartResult) -> Unit
    ) {
        if (StorageBootstrap.isReady && Looper.myLooper() == Looper.getMainLooper()) {
            onResult(startContextService(context, guid))
            return
        }
        val appContext = context.applicationContext
        readyScope.launch {
            val result = startServiceWhenReady(appContext, guid)
            withContext(Dispatchers.Main.immediate) { onResult(result) }
        }
    }

    internal fun shortcutStartGeneration(): Long = shortcutStartGeneration.value

    internal fun isShortcutStartCurrent(generation: Long): Boolean = generation == shortcutStartGeneration()

    internal suspend fun awaitShortcutStorage(generation: Long): Boolean? {
        if (!isShortcutStartCurrent(generation)) return null
        if (StorageBootstrap.isReady) return true
        return coroutineScope {
            val ready = async {
                StorageBootstrap.retry()
                StorageBootstrap.awaitReadyOrNull()
            }
            val superseded = async { shortcutStartGeneration.first { it != generation } }
            try {
                select<Boolean?> {
                    superseded.onAwait { null }
                    ready.onAwait { if (isShortcutStartCurrent(generation)) it else null }
                }
            } finally {
                ready.cancel()
                superseded.cancel()
            }
        }
    }

    /** Tasker shares the shortcut generation so stops also invalidate already queued service intents. */
    @MainThread
    internal fun startServiceFromShortcut(
        context: Context,
        generation: Long,
        guid: String? = null
    ): ServiceStartResult {
        if (!isShortcutStartCurrent(generation)) return ServiceStartResult.Skipped
        return startContextService(context, guid = guid, shortcutGeneration = generation)
    }

    internal fun isObsoleteShortcutStart(intent: Intent?): Boolean =
        intent != null && intent.hasExtra(EXTRA_SHORTCUT_START_GENERATION) &&
            !isShortcutStartCurrent(intent.getLongExtra(EXTRA_SHORTCUT_START_GENERATION, Long.MIN_VALUE))

    @MainThread
    internal fun stopServiceFromShortcut() {
        shortcutStartGeneration.update { it + 1 }
        CoreServiceManager.stopAttachedService()
    }

    fun stopService(context: Context) {
        MessageHelper.sendMsg2Service(context, AppConfig.MSG_STATE_STOP, "")
    }

    /** Restarts the active daemon without starting a stopped service. */
    fun restartService(context: Context) {
        MessageHelper.sendMsg2Service(context, AppConfig.MSG_STATE_RESTART, "")
    }

    /** Restarts the active daemon, or delegates to the caller's permission-aware start flow. */
    fun restartServiceOrStart(context: Context, startIfStopped: () -> Unit) {
        MessageHelper.sendMsg2ServiceForResult(context, AppConfig.MSG_STATE_RESTART, "") { handled ->
            if (!handled) startIfStopped()
        }
    }

    private fun startContextService(
        context: Context,
        guid: String?,
        shortcutGeneration: Long? = null
    ): ServiceStartResult {
        val shortcut = shortcutGeneration != null
        val startNotice = if (Prefs.bool(AppConfig.PREF_PROXY_SHARING)) {
            ServiceStartNotice.ProxySharingWarning
        } else {
            ServiceStartNotice.Starting
        }
        val rejectedNotice = startNotice.takeUnless { shortcut }

        val isRootMode = SettingsManager.isRootMode()
        val intent = if (isRootMode) {
            LogUtil.i(AppConfig.TAG, "LauncherManager: Starting Root service")
            Intent(context.applicationContext, CoreRootService::class.java)
        } else if (SettingsManager.isVpnMode()) {
            LogUtil.i(AppConfig.TAG, "LauncherManager: Starting VPN service")
            Intent(context.applicationContext, CoreVpnService::class.java)
        } else {
            LogUtil.i(AppConfig.TAG, "LauncherManager: Starting Proxy service")
            Intent(context.applicationContext, CoreProxyOnlyService::class.java)
        }.apply {
            guid?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_SELECTED_GUID, it) }
            shortcutGeneration?.let { putExtra(EXTRA_SHORTCUT_START_GENERATION, it) }
        }

        return try {
            ContextCompat.startForegroundService(context, intent)
            ServiceStartResult.Accepted(startNotice)
        } catch (e: SecurityException) {
            LogUtil.e(AppConfig.TAG, "LauncherManager: Missing permission to start foreground service", e)
            ServiceStartResult.Rejected(rejectedNotice, e.message ?: e.javaClass.simpleName)
        } catch (e: RuntimeException) {
            LogUtil.e(AppConfig.TAG, "LauncherManager: ${e.message}", e)
            val foregroundStartDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e.javaClass.name == "android.app.ForegroundServiceStartNotAllowedException"
            val reason = if (shortcut || foregroundStartDenied) e.message ?: e.javaClass.simpleName else null
            ServiceStartResult.Rejected(rejectedNotice, reason)
        }
    }
}
