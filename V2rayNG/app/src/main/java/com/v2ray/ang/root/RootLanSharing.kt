package com.v2ray.ang.root

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.settings.Prefs
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking


object RootLanSharing {

    private var lanSharingStarted = false
    private var lanShareJob: Job? = null

    /**
     * Optional root feature: share the proxy with tethered LAN/USB clients while the
     * device itself stays on the VpnService. Runs a dedicated client hev-socks5-tunnel
     * off the main thread so the su calls don't block service startup.
     * The cheap, usually-false preference is checked first so the common path
     * short-circuits before touching root state.
     */
    @Synchronized
    fun startClientSharing(context: Context, socksPort: Int, scope: CoroutineScope) {
        if (!Prefs.bool(AppConfig.PREF_ROOT_LAN_SHARING, false) || lanShareJob != null) return

        lanShareJob = scope.launch {
            try {
                if (!RootManager.cachedRoot() && !RootManager.refresh()) {
                    LogUtil.w(AppConfig.TAG, "Root LAN sharing not started: root access unavailable in VPN process")
                    reportFailure(context)
                    return@launch
                }
                ensureActive()
                lanSharingStarted = true
                if (!RootProxyManager.startClientSharing(context, socksPort)) {
                    ensureActive()
                    reportFailure(context)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                LogUtil.e(AppConfig.TAG, "Root LAN sharing setup failed", e)
                reportFailure(context)
            }
        }
    }

    private fun reportFailure(context: Context) {
        MessageHelper.sendMsg2UI(context, AppConfig.MSG_WARN_ROOT_LAN_SHARING, "")
    }

    /**
     * Remove LAN/tethering sharing rules + helper before stopping the core. Wait for the
     * async setup to finish first, otherwise a stop during setup tears down before the
     * rules are installed and they leak (orphan FORWARD/policy-routing rules + client tun).
     */
    @Synchronized
    fun stopClientSharing(context: Context) {
        val job = lanShareJob ?: return
        runBlocking { job.cancelAndJoin() }
        lanShareJob = null
        if (lanSharingStarted) {
            lanSharingStarted = false
            RootProxyManager.stop(context)
        }
    }
}
