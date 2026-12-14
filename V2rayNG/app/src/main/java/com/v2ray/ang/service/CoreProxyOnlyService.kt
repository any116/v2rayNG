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
import com.v2ray.ang.util.LogUtil
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class CoreProxyOnlyService : Service(), ServiceControl {

    @Inject
    @IoDispatcher
    lateinit var io: CoroutineDispatcher

    private val serviceScope by lazy { CoroutineScope(SupervisorJob() + io) }
    private var startJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        LogUtil.i(AppConfig.TAG, "StartCore-Proxy: Service created")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        NotificationManager.refreshNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Before any database access, same reason as the VPN service.
        if (!CoreServiceManager.attachService(this)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        NotificationManager.ensureForeground()
        if (LauncherManager.isObsoleteShortcutStart(intent)) {
            if (startJob?.isActive != true && !CoreServiceManager.isRunning()) stopSelf(startId)
            return START_NOT_STICKY
        }
        LogUtil.i(AppConfig.TAG, "StartCore-Proxy: Service command received")

        if (startJob?.isActive == true || CoreServiceManager.isRunning()) {
            LogUtil.i(AppConfig.TAG, "StartCore-Proxy: Core is already running or starting")
            return START_STICKY
        }

        val requestToken = CoreServiceManager.beginStart(this) ?: run {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val requestedGuid = intent?.getStringExtra(LauncherManager.EXTRA_SELECTED_GUID)
        startJob = serviceScope.launch {
            val socksPort = CoreStartup.prepareLaunch(this@CoreProxyOnlyService)
            if (socksPort == null) {
                LogUtil.e(AppConfig.TAG, "StartCore-Proxy: storage not ready; aborting start")
                // The start command was already accepted; without a terminal message the UI,
                // tile and widget would keep waiting for a start that never happens.
                MessageHelper.sendMsg2UI(
                    this@CoreProxyOnlyService,
                    AppConfig.MSG_STATE_START_FAILURE,
                    getString(R.string.boot_storage_not_ready)
                )
                stopSelf()
                return@launch
            }
            if (!CoreServiceManager.adoptSelectedGuid(this@CoreProxyOnlyService, requestedGuid)) {
                stopSelf()
                return@launch
            }
            if (!CoreServiceManager.startCoreLoop(null, requestToken, socksPort)) {
                LogUtil.e(AppConfig.TAG, "StartCore-Proxy: Failed to start core loop")
                stopSelf()
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        CoreServiceManager.requestStop(this)
        serviceScope.cancel()
        CoreServiceManager.stopCoreLoop(this)
        CoreServiceManager.detachService(this)
        super.onDestroy()
    }

    override fun getService(): Service = this

    override fun startService() {
        // do nothing
    }

    override fun stopService() {
        CoreServiceManager.requestStop(this)
        startJob?.cancel()
        stopSelf()
    }

    override fun vpnProtect(socket: Int): Boolean = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun attachBaseContext(newBase: Context?) {
        val base = requireNotNull(newBase) { "attachBaseContext called with null" }
        super.attachBaseContext(AppLocaleManager.localizedContext(base))
    }
}
