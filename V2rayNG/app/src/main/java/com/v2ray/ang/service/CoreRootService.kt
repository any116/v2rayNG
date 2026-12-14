package com.v2ray.ang.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.IBinder
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.contracts.ServiceControl
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.core.CoreStartup
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.handler.AppLocaleManager
import com.v2ray.ang.handler.NotificationManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.root.RootManager
import com.v2ray.ang.root.RootProxyManager
import com.v2ray.ang.util.LogUtil
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service for the root (system-wide) run modes. Unlike [CoreVpnService] it does not use
 * Android VpnService — traffic is routed by iptables instead (see [RootProxyManager]).
 */
@AndroidEntryPoint
class CoreRootService : Service(), ServiceControl {

    /**
     * Injected rather than hard-coded so the root shell work is driven by the same binding the data
     * layer uses. Field injection completes inside `super.onCreate()`.
     */
    @Inject
    @IoDispatcher
    lateinit var io: CoroutineDispatcher

    /**
     * `by lazy` on purpose: a property initialiser is evaluated during construction, before Hilt has
     * injected [io]. First touch is in [onStartCommand], which always runs after `onCreate()`.
     */
    private val serviceScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + io) }

    @Volatile
    private var setupJob: Job? = null

    @Volatile
    private var isStopping = false

    private val routingLock = Any()
    private var routingStarted = false

    override fun onCreate() {
        super.onCreate()
        LogUtil.i(AppConfig.TAG, "StartCore-Root: Service created")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        NotificationManager.refreshNotification()
    }

    @Synchronized
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Before any database access, same reason as the VPN service.
        if (!CoreServiceManager.attachService(this)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        NotificationManager.ensureForeground()
        if (LauncherManager.isObsoleteShortcutStart(intent)) {
            if (setupJob?.isActive != true && !CoreServiceManager.isRunning()) stopSelf(startId)
            return START_NOT_STICKY
        }
        LogUtil.i(AppConfig.TAG, "StartCore-Root: command received")

        if (isStopping) {
            LogUtil.w(AppConfig.TAG, "StartCore-Root: start ignored while stopping")
            return START_NOT_STICKY
        }
        if (setupJob?.isActive == true) {
            LogUtil.i(AppConfig.TAG, "StartCore-Root: start already in progress")
            return START_STICKY
        }
        if (CoreServiceManager.isRunning()) {
            LogUtil.i(AppConfig.TAG, "StartCore-Root: Core is already running")
            return START_STICKY
        }

        val requestToken = CoreServiceManager.beginStart(this) ?: run {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val requestedGuid = intent?.getStringExtra(LauncherManager.EXTRA_SELECTED_GUID)

        // Equivalent commands must not cancel an accepted launch after it has started the
        // core but before routing is installed. Keep one service-owned setup until it finishes.
        setupJob = serviceScope.launch {
            try {
                ensureActive()
                if (isStopping) return@launch
                val granted = RootManager.refresh()
                ensureActive()
                if (!granted) {
                    MessageHelper.sendMsg2UI(
                        this@CoreRootService,
                        AppConfig.MSG_STATE_START_FAILURE,
                        getString(R.string.toast_root_required)
                    )
                    stopService()
                    return@launch
                }
                val socksPort = CoreStartup.prepareLaunch(this@CoreRootService)
                if (socksPort == null) {
                    LogUtil.e(AppConfig.TAG, "StartCore-Root: storage not ready; aborting start")
                    MessageHelper.sendMsg2UI(
                        this@CoreRootService,
                        AppConfig.MSG_STATE_START_FAILURE,
                        getString(R.string.boot_storage_not_ready)
                    )
                    stopService()
                    return@launch
                }
                ensureActive()
                if (!CoreServiceManager.adoptSelectedGuid(this@CoreRootService, requestedGuid)) {
                    stopService()
                    return@launch
                }
                ensureActive()
                if (isStopping) return@launch
                // Foreground first, then core on IO, then routing to the live SOCKS port.
                if (!CoreServiceManager.startCoreLoop(null, requestToken, socksPort)) {
                    LogUtil.e(AppConfig.TAG, "StartCore-Root: core failed to start")
                    stopService()
                    return@launch
                }
                // Native startup can block without observing coroutine cancellation. A stop
                // in that window must not install root rules after the core is stopped.
                ensureActive()
                if (isStopping) return@launch
                val installed = synchronized(routingLock) {
                    ensureActive()
                    if (isStopping) return@launch
                    routingStarted = true
                    RootProxyManager.start(this@CoreRootService, socksPort)
                }
                if (!installed) {
                    LogUtil.e(AppConfig.TAG, "StartCore-Root: failed to start root mode, stopping")
                    stopService()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "StartCore-Root: setup failed unexpectedly", e)
                MessageHelper.sendMsg2UI(
                    this@CoreRootService,
                    AppConfig.MSG_STATE_START_FAILURE,
                    e.message.orEmpty()
                )
                stopService()
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        isStopping = true
        CoreServiceManager.requestStop(this)
        serviceScope.cancel()
        setupJob = null
        try {
            synchronized(routingLock) {
                if (routingStarted) RootProxyManager.stop(this)
            }
        } finally {
            CoreServiceManager.stopCoreLoop(this)
            CoreServiceManager.detachService(this)
            super.onDestroy()
        }
    }

    override fun getService(): Service = this

    override fun startService() {
        // do nothing
    }

    @Synchronized
    override fun stopService() {
        // Mark the stop before Android dispatches onDestroy: startup runs on another thread.
        isStopping = true
        CoreServiceManager.requestStop(this)
        setupJob?.cancel()
        stopSelf()
    }

    override fun vpnProtect(socket: Int): Boolean = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun attachBaseContext(newBase: Context?) {
        // Must not touch any injected field here — injection has not happened yet.
        val base = requireNotNull(newBase) { "attachBaseContext called with null" }
        super.attachBaseContext(AppLocaleManager.localizedContext(base))
    }
}
