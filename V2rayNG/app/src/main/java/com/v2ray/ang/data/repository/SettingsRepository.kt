package com.v2ray.ang.data.repository

import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.VPN
import com.v2ray.ang.data.entities.SettingsEntry
import com.v2ray.ang.data.repository.theme.ThemeStore
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.settings.BoolPref
import com.v2ray.ang.dto.settings.SettingsPrefs
import com.v2ray.ang.enums.settings.AppThemeMode
import com.v2ray.ang.dto.settings.StringPref
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.root.RootManager
import com.v2ray.ang.util.MultiplexPolicy
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher

open class SettingsRepository @Inject constructor(
    private val settings: SettingsStore,
    private val theme: ThemeStore,
    @IoDispatcher io: CoroutineDispatcher
) : BaseRepository(io) {

    open suspend fun load(): SettingsPrefs {
        settings.awaitReady()

        val bools = BoolPref.entries.associateWithTo(LinkedHashMap()) { settings.bool(it.key, it.default) }
        val strings = StringPref.entries.associateWith { pref ->
            val value = settings.string(pref.key, pref.default) ?: pref.default
            when (pref) {
                StringPref.MUX_MAX_INNER_CONNS, StringPref.MUX_XUDP_MAX_INNER_CONNS ->
                    MultiplexPolicy.maxInnerConns(value).toString()
                StringPref.MUX_MAX_REUSE_TIMES, StringPref.MUX_XUDP_MAX_REUSE_TIMES ->
                    MultiplexPolicy.reuseTimes(value)?.toString().orEmpty()
                else -> value
            }
        }
        bools[BoolPref.DYNAMIC_COLOR] = theme.isDynamicColorEnabled()

        if (socksInboundForced(bools, strings)) {
            repairForced(bools, BoolPref.ENABLE_LOCAL_PROXY)
            repairForced(bools, BoolPref.SOCKS_ENABLE_UDP)
        }
        return SettingsPrefs(bools, strings, theme.isDynamicColorSupported)
    }

    /**
     * hev-socks5-tunnel (VPN) and root mode both push the whole device's traffic into the core's
     * SOCKS inbound. Mirrors CoreConfigManager.configureInbounds() exactly — if the two ever
     * disagree the menu shows a switch the core ignores.
     */
    private fun socksInboundForced(
        bools: Map<BoolPref, Boolean>,
        strings: Map<StringPref, String>,
    ): Boolean {
        val hevTunnel = strings[StringPref.MODE] == VPN && bools[BoolPref.USE_HEV_TUNNEL] == true
        val rootProxy = bools[BoolPref.ROOT_MODE_ENABLE] == true || bools[BoolPref.ROOT_LAN_SHARING] == true
        return hevTunnel || rootProxy
    }

    private suspend fun repairForced(bools: MutableMap<BoolPref, Boolean>, pref: BoolPref) {
        if (bools[pref] == true) return
        settings.putBool(pref.key, true)
        bools[pref] = true
        SettingsChangeManager.notifySettingChanged(pref.key)
    }

    open suspend fun setPreferences(bools: Map<BoolPref, Boolean>, strings: Map<StringPref, String>) {
        val dynamicColor = bools[BoolPref.DYNAMIC_COLOR]
        val themeMode = strings[StringPref.UI_MODE_NIGHT]
        when {
            dynamicColor != null -> {
                require(bools.size == 1 && strings.isEmpty())
                theme.setDynamicColorEnabled(dynamicColor)
            }
            themeMode != null -> {
                require(bools.isEmpty() && strings.size == 1)
                theme.setThemeMode(AppThemeMode.from(themeMode))
            }
            else -> {
                val entries = buildList {
                    bools.forEach { (pref, value) ->
                        add(SettingsEntry(pref.key, value.toString(), SettingsStore.KIND_BOOL))
                    }
                    strings.forEach { (pref, value) ->
                        add(SettingsEntry(pref.key, value, SettingsStore.KIND_STRING))
                    }
                }
                if (entries.isNotEmpty()) settings.putAll(entries)
            }
        }
        bools.keys.forEach { SettingsChangeManager.notifySettingChanged(it.key) }
        strings.keys.forEach { SettingsChangeManager.notifySettingChanged(it.key) }
    }

    open fun requiresServiceRestart(bools: Set<BoolPref>, strings: Set<StringPref>): Boolean =
        bools.any { !SettingsChangeManager.isUiOnly(it.key) } ||
            strings.any { !SettingsChangeManager.isUiOnly(it.key) }

    /** Re-probes after a denial, so a second tap can still raise the su prompt. */
    open suspend fun ensureRoot(): Boolean = withIO { RootManager.cachedRoot() || RootManager.refresh() }
}
