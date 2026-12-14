package com.v2ray.ang.data.repository.perappproxy

import android.app.Application
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.SettingsEntry
import com.v2ray.ang.data.repository.AppListRepository
import com.v2ray.ang.data.repository.BaseRepository
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.AppInfo
import com.v2ray.ang.dto.network.UrlContentRequest
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CoroutineDispatcher
import javax.inject.Inject

data class PerAppProxyPreferences(
    val selected: Set<String>,
    val perAppProxyEnabled: Boolean,
    val bypassMode: Boolean
)

data class PerAppProxySelection(val selected: Set<String>, val bypassMode: Boolean)

open class PerAppProxyRepository @Inject constructor(
    private val app: Application,
    private val appList: AppListRepository,
    private val settings: SettingsStore,
    @IoDispatcher io: CoroutineDispatcher
) : BaseRepository(io) {

    // ---------- Installed applications ----------

    open suspend fun loadApps(selectedSnapshot: Set<String>): List<AppInfo> =
        appList.loadApps(selectedSnapshot = selectedSnapshot, includeUnidentified = false)

    open fun filter(apps: List<AppInfo>, query: String): List<AppInfo> = appList.filter(apps, query)

    // ---------- Selection arithmetic (pure, no I/O) ----------

    /**
     * "Select all" of this screen is a toggle, unlike the picker's additive one: when every
     * visible row is already checked it clears them instead.
     *
     * @param visible only the rows currently passing the filter, so a search narrows the scope
     */
    open fun toggleAll(current: Set<String>, visible: Collection<String>): Set<String> {
        if (visible.isEmpty()) return current
        val allChecked = visible.all { it in current }
        return if (allChecked) current - visible.toSet() else appList.selectAll(current, visible)
    }

    /** Flips each visible package; entries hidden by the filter are preserved. */
    open fun invert(current: Set<String>, visible: Collection<String>): Set<String> =
        appList.invert(current, visible)

    // ---------- Persisted state ----------

    open fun loadPreferences() = PerAppProxyPreferences(
        selected = settings.stringSet(AppConfig.PREF_PER_APP_PROXY_SET),
        perAppProxyEnabled = settings.bool(AppConfig.PREF_PER_APP_PROXY, false),
        bypassMode = settings.bool(AppConfig.PREF_BYPASS_APPS, false)
    )

    open suspend fun savePreferences(preferences: PerAppProxyPreferences) = withIO {
        settings.putAll(
            listOf(
                SettingsEntry(
                    AppConfig.PREF_PER_APP_PROXY_SET,
                    JsonUtil.toJson(preferences.selected.toList()),
                    SettingsStore.KIND_SET
                ),
                SettingsEntry(
                    AppConfig.PREF_PER_APP_PROXY,
                    preferences.perAppProxyEnabled.toString(),
                    SettingsStore.KIND_BOOL
                ),
                SettingsEntry(AppConfig.PREF_BYPASS_APPS, preferences.bypassMode.toString(), SettingsStore.KIND_BOOL)
            )
        )
        SettingsChangeManager.makeRestartService()
    }

    // ---------- Recommended list ----------

    open suspend fun fetchRecommendedList(): Set<String> = withIO {
        val url = AppConfig.ANDROID_PACKAGE_NAME_LIST_URL
        val direct = HttpUtil.getUrlContent(UrlContentRequest(url = url, timeout = TIMEOUT_MS))
            ?.let(::parseRecommendedPackages)?.takeIf { it.isNotEmpty() }
        val downloaded = direct ?: SettingsManager.getHttpPort().takeIf { it != 0 }?.let { httpPort ->
            HttpUtil.getUrlContent(
                UrlContentRequest(
                    url = url,
                    timeout = TIMEOUT_MS,
                    httpPort = httpPort,
                    proxyUsername = SettingsManager.getSocksUsername(),
                    proxyPassword = SettingsManager.getSocksPassword()
                )
            )?.let(::parseRecommendedPackages)?.takeIf { it.isNotEmpty() }
        }

        downloaded ?: runCatching { parseRecommendedPackages(Utils.readTextFromAssets(app, BUNDLED_PROXY_LIST)) }
            .onFailure { LogUtil.e(AppConfig.TAG, "Failed to read bundled proxy list", it) }
            .getOrDefault(emptySet())
    }

    open fun recommendedSelection(
        installed: Set<String>,
        recommended: Set<String>,
        bypassMode: Boolean
    ): Set<String>? = resolveRecommendedSelection(installed, recommended, bypassMode)

    // ---------- Clipboard ----------

    open suspend fun readClipboard(): String = withIO { Utils.getClipboard(app) }

    open suspend fun importSelection(
        content: String,
        installed: Set<String>,
        bypassMode: Boolean
    ): PerAppProxySelection? = withIO { decodeClipboardSelection(content, installed, bypassMode) }

    open suspend fun exportSelection(bypassMode: Boolean, selection: Set<String>): Boolean = withIO {
        Utils.trySetClipboard(app, encodeClipboardSelection(PerAppProxySelection(selection, bypassMode)))
    }

    private companion object {
        const val TIMEOUT_MS = 10000
        const val BUNDLED_PROXY_LIST = "proxy_package_name"
    }
}
