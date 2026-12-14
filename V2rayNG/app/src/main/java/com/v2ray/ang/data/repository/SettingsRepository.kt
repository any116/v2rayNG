package com.v2ray.ang.data.repository

import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.VPN
import com.v2ray.ang.data.entities.SettingsEntry
import com.v2ray.ang.data.repository.theme.ThemeStore
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.enums.network.RootCertificateProvider
import com.v2ray.ang.enums.network.VpnInterfaceAddressConfig
import com.v2ray.ang.enums.settings.AppThemeMode
import com.v2ray.ang.enums.settings.Language
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.root.RootManager
import com.v2ray.ang.util.MultiplexPolicy
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher

enum class BoolPref(val key: String, val default: Boolean) {
    SPEED_ENABLED(AppConfig.PREF_SPEED_ENABLED, false),
    CONFIRM_REMOVE(AppConfig.PREF_CONFIRM_REMOVE, false),
    DOUBLE_COLUMN_DISPLAY(AppConfig.PREF_DOUBLE_COLUMN_DISPLAY, false),
    GROUP_ALL_DISPLAY(AppConfig.PREF_GROUP_ALL_DISPLAY, false),

    IPV6_ENABLED(AppConfig.PREF_IPV6_ENABLED, false),
    PREFER_IPV6(AppConfig.PREF_PREFER_IPV6, false),
    LOCAL_DNS(AppConfig.PREF_LOCAL_DNS_ENABLED, false),
    FAKE_DNS(AppConfig.PREF_FAKE_DNS_ENABLED, false),
    DNS_SERVE_STALE(AppConfig.PREF_DNS_SERVE_STALE, false),
    DNS_VALIDATE_REGION(AppConfig.PREF_DNS_VALIDATE_REGION, true),
    APPEND_HTTP_PROXY(AppConfig.PREF_APPEND_HTTP_PROXY, false),
    USE_HEV_TUNNEL(AppConfig.PREF_USE_HEV_TUNNEL, true),

    SNIFFING_ENABLED(AppConfig.PREF_SNIFFING_ENABLED, true),
    ROUTE_ONLY(AppConfig.PREF_ROUTE_ONLY_ENABLED, false),
    ENABLE_LOCAL_PROXY(AppConfig.PREF_ENABLE_LOCAL_PROXY, true),
    PROXY_SHARING(AppConfig.PREF_PROXY_SHARING, false),
    DYNAMIC_SOCKS_PORT(AppConfig.PREF_DYNAMIC_SOCKS_PORT, false),
    SOCKS_ENABLE_UDP(AppConfig.PREF_SOCKS_ENABLE_UDP, AppConfig.SOCKS_ENABLE_UDP_DEFAULT),

    MUX_ENABLED(AppConfig.PREF_MUX_ENABLED, false),
    FRAGMENT_ENABLED(AppConfig.PREF_FRAGMENT_ENABLED, false),

    IS_BOOTED(AppConfig.PREF_IS_BOOTED, false),
    ROOT_MODE_ENABLE(AppConfig.PREF_ROOT_MODE_ENABLE, false),
    ROOT_LAN_SHARING(AppConfig.PREF_ROOT_LAN_SHARING, false),
    AUTO_CHECK_UPDATE(AppConfig.PREF_AUTO_CHECK_UPDATE, false),
    PREDICTIVE_BACK(AppConfig.PREF_PREDICTIVE_BACK, true),

    DYNAMIC_COLOR(AppConfig.PREF_DYNAMIC_COLOR, true);

    /** Single source for "does this need a core restart", shared with legacy consumers. */
    val uiOnly: Boolean get() = SettingsChangeManager.isUiOnly(key)
}

/** String-valued preferences (plain text, number text or single-choice list). */
enum class StringPref(val key: String, val default: String) {
    LANGUAGE(AppConfig.PREF_LANGUAGE, Language.AUTO.code),
    UI_MODE_NIGHT(AppConfig.PREF_UI_MODE_NIGHT, AppThemeMode.System.value),

    VPN_DNS(AppConfig.PREF_VPN_DNS, ""),
    VPN_BYPASS_LAN(AppConfig.PREF_VPN_BYPASS_LAN, "0"),
    VPN_INTERFACE_ADDRESS(
        AppConfig.PREF_VPN_INTERFACE_ADDRESS_CONFIG_INDEX,
        VpnInterfaceAddressConfig.OPTION_1.index.toString()
    ),
    VPN_MTU(AppConfig.PREF_VPN_MTU, ""),
    HEV_LOGLEVEL(AppConfig.PREF_HEV_TUNNEL_LOGLEVEL, AppConfig.HEVTUN_LOGLEVEL),
    HEV_RW_TIMEOUT(AppConfig.PREF_HEV_TUNNEL_RW_TIMEOUT, ""),

    SOCKS_PORT(AppConfig.PREF_SOCKS_PORT, ""),
    SOCKS_USERNAME(AppConfig.PREF_SOCKS_USERNAME, ""),
    SOCKS_PASSWORD(AppConfig.PREF_SOCKS_PASSWORD, ""),
    REMOTE_DNS(AppConfig.PREF_REMOTE_DNS, ""),
    DOMESTIC_DNS(AppConfig.PREF_DOMESTIC_DNS, ""),
    DNS_PARALLEL_QUERY(AppConfig.PREF_DNS_PARALLEL_QUERY, AppConfig.DNS_PARALLEL_QUERY_AUTO),
    DNS_HOSTS(AppConfig.PREF_DNS_HOSTS, ""),
    CORE_LOGLEVEL(AppConfig.PREF_LOGLEVEL, "warning"),
    // Was "0" while both read sites fell back to "1".
    OUTBOUND_RESOLVE(
        AppConfig.PREF_OUTBOUND_DOMAIN_RESOLVE_METHOD, AppConfig.OUTBOUND_DOMAIN_RESOLVE_DEFAULT
    ),

    MUX_CONCURRENCY(AppConfig.PREF_MUX_CONCURRENCY, AppConfig.MUX_CONCURRENCY_DEFAULT.toString()),
    MUX_XUDP_CONCURRENCY(AppConfig.PREF_MUX_XUDP_CONCURRENCY, AppConfig.MUX_CONCURRENCY_DEFAULT.toString()),
    MUX_XUDP_QUIC(AppConfig.PREF_MUX_XUDP_QUIC, "reject"),

    FRAGMENT_PACKETS(AppConfig.PREF_FRAGMENT_PACKETS, "tlshello"),
    FRAGMENT_LENGTH(AppConfig.PREF_FRAGMENT_LENGTH, "50-100"),
    FRAGMENT_INTERVAL(AppConfig.PREF_FRAGMENT_INTERVAL, "10-20"),
    FRAGMENT_MAXSPLIT(AppConfig.PREF_FRAGMENT_MAXSPLIT, "10"),

    HYSTERIA2_HOP_INTERVAL(AppConfig.PREF_HYSTERIA2_HOP_INTERVAL, AppConfig.HYSTERIA2_HOP_INTERVAL_DEFAULT),

    OBS_LEAST_PING_INTERVAL(
        AppConfig.PREF_OBSERVATORY_LEAST_PING_INTERVAL, AppConfig.OBSERVATORY_LEAST_PING_INTERVAL
    ),
    OBS_LEAST_LOAD_INTERVAL(
        AppConfig.PREF_OBSERVATORY_LEAST_LOAD_INTERVAL, AppConfig.OBSERVATORY_LEAST_LOAD_INTERVAL
    ),
    OBS_LEAST_LOAD_METHOD(
        AppConfig.PREF_OBSERVATORY_LEAST_LOAD_METHOD, AppConfig.OBSERVATORY_LEAST_LOAD_METHOD
    ),
    OBS_LEAST_LOAD_SAMPLING(
        AppConfig.PREF_OBSERVATORY_LEAST_LOAD_SAMPLING, AppConfig.OBSERVATORY_LEAST_LOAD_SAMPLING
    ),
    OBS_LEAST_LOAD_TIMEOUT(
        AppConfig.PREF_OBSERVATORY_LEAST_LOAD_TIMEOUT, AppConfig.OBSERVATORY_LEAST_LOAD_TIMEOUT
    ),

    DELAY_TEST_URL(AppConfig.PREF_DELAY_TEST_URL, ""),
    REAL_PING_CONCURRENCY(AppConfig.PREF_REAL_PING_CONCURRENCY, "16"),
    IP_API_URL(AppConfig.PREF_IP_API_URL, ""),
    ROOT_CERTIFICATE_PROVIDER(AppConfig.PREF_ROOT_CERTIFICATE_PROVIDER, RootCertificateProvider.SYSTEM.value),

    MODE(AppConfig.PREF_MODE, VPN);

    val uiOnly: Boolean get() = SettingsChangeManager.isUiOnly(key)
}

/** One-shot snapshot of every persisted preference, read in a single IO hop. */
data class SettingsPrefs(
    val bools: Map<BoolPref, Boolean> = emptyMap(),
    val strings: Map<StringPref, String> = emptyMap(),
    val dynamicColorSupported: Boolean = false,
)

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
                StringPref.MUX_CONCURRENCY, StringPref.MUX_XUDP_CONCURRENCY ->
                    MultiplexPolicy.legacyConcurrency(value).toString()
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

    /** Re-probes after a denial, so a second tap can still raise the su prompt. */
    open suspend fun ensureRoot(): Boolean = withIO { RootManager.cachedRoot() || RootManager.refresh() }
}
