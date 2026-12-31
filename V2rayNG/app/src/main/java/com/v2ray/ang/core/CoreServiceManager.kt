package com.v2ray.ang.core

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.content.ContextCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.contracts.IDialerService
import com.v2ray.ang.contracts.ServiceControl
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.PlatformDependencies
import com.v2ray.ang.dto.connection.ConnectionTestResponse
import com.v2ray.ang.dto.connection.ConnectionTestResult
import com.v2ray.ang.dto.core.CoreConfigContext
import com.v2ray.ang.dto.core.OutboundTrafficStat
import com.v2ray.ang.enums.core.BrowserDialerMode
import com.v2ray.ang.handler.NotificationManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.helper.ServiceStartFeedback
import com.v2ray.ang.service.DialerNativeService
import com.v2ray.ang.service.DialerWebviewService
import com.v2ray.ang.service.NetworkMonitor
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.ProcessFinder
import java.lang.ref.SoftReference
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds

object CoreServiceManager {

    private val coreController: CoreController = CoreNativeManager.newCoreController(CoreCallback())
    private val mMsgReceive = ReceiveMessageHandler()
    @Volatile
    private var currentConfig: ProfileItem? = null
    private var processFinder: XrayProcessFinder? = null
    private var browserDialer: IDialerService? = null
    private var networkMonitor: NetworkMonitor? = null

    private val coreLifecycleMutex = Mutex()
    private val lifecycleGeneration = AtomicLong(0)
    private val reloadSequence = AtomicLong(0)
    private val lifecycleJobsLock = Any()
    private var reloadJob: Job? = null
    private var stopJob: Job? = null
    private var receiverOwner: Service? = null
    private var stopping = false
    private var reloading = false
    private var probeEpoch = 0L

    /** Tun descriptor the core was started with; null in proxy-only and root modes. */
    @Volatile
    private var currentVpnInterface: ParcelFileDescriptor? = null

    // The VPN's advertised HTTP proxy and tun2socks keep this port during a network handover.
    // Protected by coreLifecycleMutex, like the core launch/reload itself.
    private var currentSocksPort: Int? = null

    // Protected by coreLifecycleMutex. A handover is not permission to adopt a new DB selection.
    private var currentConfigContext: CoreConfigContext? = null

    private val bgScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Uncaught background failure", error)
        }
    )

    @Volatile
    var serviceControl: SoftReference<ServiceControl>? = null
        private set

    internal fun attachService(control: ServiceControl): Boolean {
        synchronized(lifecycleJobsLock) {
            val active = serviceControl?.get()
            if (active === control) return true
            if (active != null && receiverOwner != null) return false
            serviceControl = SoftReference(control)
            val service = control.getService()
            CoreNativeManager.initCoreEnv(service)
            if (processFinder == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                processFinder = XrayProcessFinder(service)
                coreController.registerProcessFinder(processFinder)
            }
            return true
        }
    }

    internal fun beginStart(service: Service): Long? = synchronized(lifecycleJobsLock) {
        if (getService() !== service || stopping) return@synchronized null
        try {
            registerReceiverSafely(service)
            lifecycleGeneration.get()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: receiver registration failed", e)
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, e.message.orEmpty())
            null
        }
    }

    internal fun stopAttachedService() {
        val control = synchronized(lifecycleJobsLock) {
            val attached = serviceControl?.get() ?: return
            if (receiverOwner === attached.getService()) invalidateSession()
            attached
        }
        control.stopService()
    }

    internal fun requestStop(service: Service) {
        synchronized(lifecycleJobsLock) {
            if (receiverOwner === service) invalidateSession()
        }
    }

    private fun invalidateSession() {
        if (stopping) return
        stopping = true
        lifecycleGeneration.incrementAndGet()
        currentConfig = null
        reloading = false
        probeEpoch++
        reloadJob?.cancel()
        reloadJob = null
    }

    internal fun detachService(control: ServiceControl) {
        synchronized(lifecycleJobsLock) {
            if (serviceControl?.get() === control) serviceControl = null
        }
    }

    fun isRunning() = currentConfig != null

    fun getRunningServerName() = currentConfig?.remarks.orEmpty()

    fun getCurrentConfig(): ProfileItem? = currentConfig?.copy()

    /** Captures the lifecycle generation when a start request is accepted. */
    private fun startRequestToken(): Long = lifecycleGeneration.get()

    internal suspend fun adoptSelectedGuid(context: Context, guid: String?): Boolean {
        if (guid.isNullOrBlank()) return true
        try {
            if (PlatformDependencies.profileDao(context).selectTaskerProfile(guid)) return true
            LogUtil.w(AppConfig.TAG, "StartCore-Manager: requested profile $guid is unavailable")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: failed to adopt guid $guid", e)
        }
        MessageHelper.sendMsg2UI(
            context,
            AppConfig.MSG_STATE_START_FAILURE,
            context.getString(R.string.tasker_profile_unavailable)
        )
        return false
    }

    /**
     * Starts the core. Suspends for the whole startup sequence, so callers must run it in a scope:
     * the foreground notification is already posted by then, and the database work must not sit
     * between NotificationManager.ensureForeground() and the tun setup.
     *
     * @return false when the core is already running or no service is attached.
     */
    suspend fun startCoreLoop(
        vpnInterface: ParcelFileDescriptor?,
        requestToken: Long = startRequestToken(),
        socksPort: Int? = null,
    ): Boolean {
        val pendingStop = synchronized(lifecycleJobsLock) { stopJob }
        pendingStop?.join()
        if (requestToken != lifecycleGeneration.get()) return false
        return coreLifecycleMutex.withLock {
            if (requestToken != lifecycleGeneration.get()) return@withLock false
            startCoreLoopLocked(vpnInterface, requestToken, socksPort)
        }
    }

    private suspend fun startCoreLoopLocked(
        vpnInterface: ParcelFileDescriptor?,
        requestToken: Long,
        socksPort: Int?,
    ): Boolean {
        if (isRunning() || coreController.isRunning) {
            LogUtil.w(AppConfig.TAG, "StartCore-Manager: Core already running")
            return false
        }
        val service = getService() ?: run {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Service is null")
            return false
        }
        return try {
            doStartCoreLoop(service, vpnInterface, requestToken, socksPort ?: SettingsManager.getSocksPort())
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            synchronized(lifecycleJobsLock) {
                if (requestToken == lifecycleGeneration.get() && service === getService()) {
                    val message = e.message?.takeUnless { it.isBlank() } ?: e.javaClass.simpleName
                    LogUtil.e(AppConfig.TAG, "StartCore-Manager: $message", e)
                    MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, message)
                }
            }
            false
        }
    }

    @Throws(Exception::class)
    private suspend fun doStartCoreLoop(
        service: Service,
        vpnInterface: ParcelFileDescriptor?,
        requestToken: Long,
        socksPort: Int,
    ) {
        ensureStartCurrent(requestToken)
        val profileDao = PlatformDependencies.profileDao(service)
        val settings = PlatformDependencies.settingsStore(service)
        val guid = profileDao.selectedGuid()
            ?: settings.string(SettingsStore.KEY_SELECTED_SERVER)
            ?: error("No server selected")
        val configContext = CoreConfigContextBuilder.build(service, guid)
            ?: error("Failed to build config context")
        launchCore(service, vpnInterface, socksPort, configContext, requestToken)
    }

    private fun ensureStartCurrent(requestToken: Long) {
        if (requestToken != lifecycleGeneration.get()) throw CancellationException("Core stopped")
    }

    private fun registerReceiverSafely(service: Service) {
        if (receiverOwner === service) return
        check(receiverOwner == null) { "Another core service is still attached" }
        val filter = IntentFilter(AppConfig.BROADCAST_ACTION_SERVICE)
        filter.addAction(Intent.ACTION_SCREEN_ON)
        filter.addAction(Intent.ACTION_SCREEN_OFF)
        filter.addAction(Intent.ACTION_USER_PRESENT)
        ContextCompat.registerReceiver(service, mMsgReceive, filter, Utils.receiverFlags())
        receiverOwner = service
    }

    private fun unregisterReceiverSafely(service: Service) {
        if (receiverOwner !== service) return
        receiverOwner = null
        try {
            service.unregisterReceiver(mMsgReceive)
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "StartCore-Manager: Failed to unregister receiver", e)
        }
    }

    private suspend fun launchCore(
        service: Service,
        vpnInterface: ParcelFileDescriptor?,
        socksPort: Int,
        configContext: CoreConfigContext,
        requestToken: Long,
        isReload: Boolean = false
    ) {
        val context = currentCoroutineContext()
        val config = configContext.selectedProfile
        val result = CoreConfigManager.getV2rayConfig(configContext, socksPort)
        check(result.status && result.content.isNotBlank()) {
            result.errorMessage.ifBlank { "Failed to get V2Ray config" }
        }
        context.ensureActive()
        ensureStartCurrent(requestToken)
        val tunFd = if (SettingsManager.isUsingHevTun()) 0 else vpnInterface?.fd ?: 0
        val dialerMode = BrowserDialerMode.from(config.browserDialerMode)
        val dialerAddr = if (dialerMode != null) "127.0.0.1:${Utils.findRandomFreePort()}" else ""
        if (isReload) {
            coreController.stopLoop()
            stopDialer()
        }
        ensureStartCurrent(requestToken)
        if (dialerAddr.isNotEmpty()) CoreNativeManager.reconcileBrowserDialer(dialerAddr)
        coreController.startLoop(result.content, tunFd)
        ensureStartCurrent(requestToken)
        check(coreController.isRunning) { "Core failed to start" }
        browserDialer = when (dialerMode) {
            BrowserDialerMode.OKHTTP -> DialerNativeService()
            BrowserDialerMode.WEBVIEW -> DialerWebviewService()
            null -> null
        }
        browserDialer?.start(service, dialerAddr)

        synchronized(lifecycleJobsLock) {
            ensureStartCurrent(requestToken)
            context.ensureActive()
            check(getService() === service && receiverOwner === service)
            currentVpnInterface = vpnInterface
            currentConfigContext = configContext
            currentSocksPort = socksPort
            if (!isReload) startNetworkMonitor(service, requestToken)
            NotificationManager.showNotification(config)
            currentConfig = config
            reloading = false
            NotificationManager.startSpeedNotification()
            if (!isReload) {
                if (config.insecure == true && config.pinnedCA256.isNullOrEmpty()) {
                    MessageHelper.sendMsg2UI(service, AppConfig.MSG_WARN_INSECURE, "")
                }
                MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_SUCCESS, "")
            }
        }
    }

    private fun stopDialer() {
        CoreNativeManager.reconcileBrowserDialer("")
        val dialer = browserDialer ?: return
        browserDialer = null
        runCatching { dialer.stop() }
            .onFailure { LogUtil.w(AppConfig.TAG, "StartCore-Manager: Failed to stop dialer", it) }
    }

    internal fun stopCoreLoop(service: Service) {
        synchronized(lifecycleJobsLock) {
            if (receiverOwner !== service) {
                if (receiverOwner == null && getService() === service) NotificationManager.cancelNotification()
                return
            }
            invalidateSession()
            unregisterReceiverSafely(service)
            stopping = false
            val previous = stopJob
            stopJob = bgScope.launch {
                previous?.join()
                coreLifecycleMutex.withLock {
                    networkMonitor?.unregister()
                    networkMonitor = null
                    currentVpnInterface = null
                    currentConfigContext = null
                    currentSocksPort = null
                    stopDialer()
                    try {
                        coreController.stopLoop()
                    } catch (e: Exception) {
                        LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to stop V2Ray loop", e)
                    }
                }
            }
            NotificationManager.cancelNotification()
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_STOP_SUCCESS, "")
        }
    }

    private fun startNetworkMonitor(service: Service, generation: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (networkMonitor != null) return

        val connectivity = service.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkMonitor = NetworkMonitor(
            connectivity = connectivity,
            onUnderlyingNetworksChanged = { networks ->
                if (generation == lifecycleGeneration.get()) serviceControl?.get()?.setUnderlyingNetworks(networks)
            },
            onHandover = { scheduleCoreReload(generation) }
        ).also { it.register() }
    }

    private fun scheduleCoreReload(generation: Long) {
        synchronized(lifecycleJobsLock) {
            if (generation != lifecycleGeneration.get() || !isRunning()) return
            val sequence = reloadSequence.incrementAndGet()
            reloadJob?.cancel()
            reloadJob = bgScope.launch { reloadCore(generation, sequence) }
        }
    }

    private suspend fun reloadCore(generation: Long, sequence: Long) {
        coreLifecycleMutex.withLock {
            val control = synchronized(lifecycleJobsLock) {
                if (generation != lifecycleGeneration.get() || sequence != reloadSequence.get() || !isRunning()) {
                    return
                }
                val attached = serviceControl?.get() ?: return
                reloading = true
                probeEpoch++
                attached
            }
            withContext(NonCancellable) {
                val service = control.getService()
                try {
                    launchCore(
                        service,
                        currentVpnInterface,
                        checkNotNull(currentSocksPort),
                        checkNotNull(currentConfigContext),
                        generation,
                        isReload = true
                    )
                } catch (e: Exception) {
                    synchronized(lifecycleJobsLock) {
                        if (generation != lifecycleGeneration.get() || getService() !== service) return@withContext
                        invalidateSession()
                        LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to reload core", e)
                        MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, e.message.orEmpty())
                    }
                    control.stopService()
                }
            }
        }
    }

    fun queryAllOutboundTrafficStats(): List<OutboundTrafficStat> {
        if (!isRunning()) return emptyList()
        return parseOutboundTrafficStats(coreController.queryAllOutboundTrafficStats())
    }

    private fun measureV2rayDelay(requestId: String): Boolean {
        if (requestId.isEmpty()) return false
        val service = getService() ?: return false
        val epoch = synchronized(lifecycleJobsLock) {
            if (!isRunning() || reloading) return false
            probeEpoch
        }
        bgScope.launch {
            var replied = false
            try {
                if (synchronized(lifecycleJobsLock) { epoch != probeEpoch }) return@launch
                val result = try {
                    val delay = coreController.measureDelay(
                        SettingsManager.getDelayTestUrl(),
                        SettingsManager.getDelayTestTimeoutSeconds()
                    )
                    ConnectionTestResult(delay, "")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ConnectionTestResult(-1L, e.message?.substringAfter("\":").orEmpty())
                }
                synchronized(lifecycleJobsLock) {
                    if (epoch != probeEpoch || !isRunning() || reloading) return@launch
                    MessageHelper.sendMsg2UI(
                        service,
                        AppConfig.MSG_MEASURE_DELAY_RESULT,
                        ConnectionTestResponse(requestId, result)
                    )
                    replied = true
                }
            } finally {
                if (!replied) MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_CANCELED, requestId)
            }
        }
        return true
    }

    private fun getService(): Service? = serviceControl?.get()?.getService()

    private class CoreCallback : CoreCallbackHandler {
        override fun startup(): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback startup")
            return 0
        }

        override fun shutdown(): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback shutdown")
            return 0
        }

        override fun onEmitStatus(l: Long, s: String?): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback onEmitStatus $s")
            return 0
        }
    }

    private class XrayProcessFinder(context: Context) : ProcessFinder {
        private val cm: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)

        override fun findProcessByConnection(
            network: String,
            srcIP: String,
            srcPort: Long,
            destIP: String,
            destPort: Long
        ): Long {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1L
            if (cm == null) return -1L
            val proto = when (network) {
                "tcp" -> OsConstants.IPPROTO_TCP
                "udp" -> OsConstants.IPPROTO_UDP
                else -> return -1L
            }

            // An unresolved destination cannot be attributed; do not guess.
            if (destIP.isBlank() || destPort == 0L) return -1L

            return try {
                cm.getConnectionOwnerUid(
                    proto,
                    InetSocketAddress(srcIP, srcPort.toInt()),
                    InetSocketAddress(destIP, destPort.toInt())
                ).toLong()
            } catch (_: Exception) {
                -1L
            }
        }
    }

    private class ReceiveMessageHandler : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val serviceControl = serviceControl?.get() ?: return
            when (intent?.getIntExtra("key", 0)) {
                AppConfig.MSG_REGISTER_CLIENT -> {
                    synchronized(lifecycleJobsLock) {
                        val running = isRunning()
                        if (isOrderedBroadcast && running) resultCode = Activity.RESULT_OK
                        MessageHelper.sendMsg2UI(
                            serviceControl.getService(),
                            if (running) AppConfig.MSG_STATE_RUNNING else AppConfig.MSG_STATE_NOT_RUNNING,
                            ""
                        )
                    }
                }

                AppConfig.MSG_UNREGISTER_CLIENT -> Unit

                AppConfig.MSG_LOCALE_CHANGED -> {
                    val localeCode = intent.getStringExtra("content")
                    NotificationManager.refreshNotification(localeCode)
                }

                AppConfig.MSG_STATE_START -> Unit

                AppConfig.MSG_STATE_STOP -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Stop service")
                    stopAttachedService()
                }

                AppConfig.MSG_STATE_RESTART -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Restart service")
                    // The UI and daemon run in separate processes, so acknowledge the active
                    // daemon before stopping it instead of relying on possibly stale UI state.
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK

                    val pendingResult = goAsync()
                    bgScope.launch {
                        try {
                            if (getService() !== serviceControl.getService()) return@launch
                            stopAttachedService()
                            delay(500L.milliseconds)
                            val context = serviceControl.getService().applicationContext
                            ServiceStartFeedback.show(context, LauncherManager.startServiceWhenReady(context))
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }

                AppConfig.MSG_MEASURE_DELAY -> {
                    val requestId = intent.getStringExtra("content").orEmpty()
                    val accepted = measureV2rayDelay(requestId)
                    if (isOrderedBroadcast && accepted) resultCode = Activity.RESULT_OK
                    if (!accepted && requestId.isNotEmpty()) {
                        MessageHelper.sendMsg2UI(
                            serviceControl.getService(),
                            AppConfig.MSG_MEASURE_DELAY_CANCELED,
                            requestId
                        )
                    }
                }
            }

            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Screen off")
                    NotificationManager.stopSpeedNotification()
                }

                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Screen on or unlocked")
                    // Restore controls without waiting for traffic, even when speed display is disabled.
                    NotificationManager.refreshNotification()
                    NotificationManager.startSpeedNotification()
                }
            }
        }
    }
}
