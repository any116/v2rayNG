package com.v2ray.ang.dto.settings

import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.VPN
import com.v2ray.ang.enums.network.RootCertificateProvider
import com.v2ray.ang.enums.network.VpnInterfaceAddressConfig
import com.v2ray.ang.enums.settings.AppThemeMode
import com.v2ray.ang.enums.settings.Language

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

    MUX_MAX_INNER_CONNS(
        AppConfig.PREF_MUX_MAX_INNER_CONNS, AppConfig.MUX_MAX_INNER_CONNS_DEFAULT.toString()
    ),
    MUX_XUDP_MAX_INNER_CONNS(
        AppConfig.PREF_MUX_XUDP_MAX_INNER_CONNS, AppConfig.MUX_MAX_INNER_CONNS_DEFAULT.toString()
    ),
    MUX_MAX_REUSE_TIMES(AppConfig.PREF_MUX_MAX_REUSE_TIMES, ""),
    MUX_XUDP_MAX_REUSE_TIMES(AppConfig.PREF_MUX_XUDP_MAX_REUSE_TIMES, ""),
    MUX_XUDP_PROXY_UDP443(AppConfig.PREF_MUX_XUDP_PROXY_UDP443, "reject"),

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
    DELAY_TEST_TIMEOUT_MS(AppConfig.PREF_DELAY_TEST_TIMEOUT_MS, AppConfig.DELAY_TEST_TIMEOUT_MS.toString()),
    REAL_PING_CONCURRENCY(AppConfig.PREF_REAL_PING_CONCURRENCY, "16"),
    IP_API_URL(AppConfig.PREF_IP_API_URL, ""),
    ROOT_CERTIFICATE_PROVIDER(AppConfig.PREF_ROOT_CERTIFICATE_PROVIDER, RootCertificateProvider.SYSTEM.value),

    MODE(AppConfig.PREF_MODE, VPN);

}

/** One-shot snapshot of persisted preferences returned to the settings UI. */
data class SettingsPrefs(
    val bools: Map<BoolPref, Boolean> = emptyMap(),
    val strings: Map<StringPref, String> = emptyMap(),
    val dynamicColorSupported: Boolean = false,
)

