package com.v2ray.ang.core

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.StorageBootstrap
import com.v2ray.ang.di.PlatformDependencies
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Head of the core startup sequence.
 *
 * Waits (bounded) for this process' [StorageBootstrap], then performs a strong-consistency
 * settings refresh and commits the launch's dynamic SOCKS port. Reading before the integrity
 * check finished would hand the core coded defaults, and a failed refresh or port write must
 * abort the start instead of leaving callers pointed at a different port.
 *
 * A failed bootstrap is retried once per core start, so a transient failure in :daemon no longer
 * requires a process restart; the wait itself is bounded so the foreground service must not sit
 * in "starting" forever.
 *
 * Deliberately does not call SettingsStore.seedDefaults(): AngApplication already does that on
 * every process start, and repeating it here would write settings rows from the daemon.
 *
 * @return the launch SOCKS port, or null when the storage layer is not usable.
 */
internal object CoreStartup {

    /** The foreground notification is already up; this only bounds a stuck file lock / import. */
    private const val STORAGE_READY_TIMEOUT_MS = 30_000L

    suspend fun prepareLaunch(context: Context): Int? {
        StorageBootstrap.retry()
        if (!StorageBootstrap.awaitReadyOrNull(STORAGE_READY_TIMEOUT_MS)) {
            LogUtil.e(AppConfig.TAG, "CoreStartup: storage not ready; core start aborted")
            return null
        }
        val socksPort = try {
            val settings = PlatformDependencies.settingsStore(context)
            settings.refresh()
            SettingsManager.prepareSocksPort(settings)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "CoreStartup: failed to prepare launch settings; core start aborted", e)
            return null
        }
        // Idempotent (skips files that already exist) and cheap. Duplicated from
        // MainRepository.prepare() on purpose: that call is deferred until the first list page
        // settles, and a fresh install with an empty list can take up to the full grace period
        // — the core must never build a config whose geosite/geoip rules point at files that
        // have not been copied out of the apk yet.
        try {
            SettingsManager.initAssets(context, context.assets)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "CoreStartup: asset copy failed", e)
        }
        currentCoroutineContext().ensureActive()
        try {
            SettingsManager.ensureRoutingRulesets(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "CoreStartup: failed to seed routing rulesets", e)
        }
        currentCoroutineContext().ensureActive()
        return socksPort
    }
}
