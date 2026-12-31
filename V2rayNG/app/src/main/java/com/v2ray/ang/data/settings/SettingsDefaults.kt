package com.v2ray.ang.data.settings

import com.v2ray.ang.AppConfig
import com.v2ray.ang.enums.network.RootCertificateProvider

/**
 * Coded defaults written once at first launch, replacing
 * SettingsManager.ensureDefaultSettings(). Order is preserved from the previous
 * implementation; every value is stored as text, matching the settings table contract.
 *
 * Only list a key here when the default must be visible in the settings UI. A default that is
 * only consumed in code belongs at the read site as the `default` argument.
 */
internal object SettingsDefaults {

    data class Entry(val key: String, val value: String, val kind: String = SettingsStore.KIND_STRING)

    val ENTRIES: List<Entry> = listOf(
        Entry(AppConfig.PREF_MODE, AppConfig.VPN),
        Entry(AppConfig.PREF_VPN_DNS, AppConfig.DNS_VPN),
        Entry(AppConfig.PREF_VPN_MTU, AppConfig.VPN_MTU.toString()),
        Entry(AppConfig.PREF_SOCKS_PORT, AppConfig.PORT_SOCKS),
        // hev UDP ASSOCIATE needs the SOCKS inbound to accept UDP; this row used to be missing.
        Entry(
            AppConfig.PREF_SOCKS_ENABLE_UDP,
            AppConfig.SOCKS_ENABLE_UDP_DEFAULT.toString(),
            SettingsStore.KIND_BOOL
        ),
        Entry(AppConfig.PREF_REMOTE_DNS, AppConfig.DNS_PROXY),
        Entry(AppConfig.PREF_DOMESTIC_DNS, AppConfig.DNS_DIRECT),
        Entry(AppConfig.PREF_DELAY_TEST_URL, AppConfig.DELAY_TEST_URL),
        Entry(AppConfig.PREF_DELAY_TEST_TIMEOUT_MS, AppConfig.DELAY_TEST_TIMEOUT_MS.toString()),
        Entry(AppConfig.PREF_IP_API_URL, AppConfig.IP_API_URL),
        Entry(AppConfig.PREF_ROOT_CERTIFICATE_PROVIDER, RootCertificateProvider.SYSTEM.value),
        Entry(AppConfig.PREF_PREDICTIVE_BACK, "true", SettingsStore.KIND_BOOL),
        // "warning" is not a member of R.array.hev_tunnel_loglevel.
        Entry(AppConfig.PREF_HEV_TUNNEL_LOGLEVEL, AppConfig.HEVTUN_LOGLEVEL),
        Entry(AppConfig.PREF_HEV_TUNNEL_RW_TIMEOUT, AppConfig.HEVTUN_RW_TIMEOUT),
        // Behaviour has always been "1"; only the UI claimed "0".
        Entry(AppConfig.PREF_OUTBOUND_DOMAIN_RESOLVE_METHOD, AppConfig.OUTBOUND_DOMAIN_RESOLVE_DEFAULT),
        Entry(AppConfig.PREF_MUX_MAX_INNER_CONNS, AppConfig.MUX_MAX_INNER_CONNS_DEFAULT.toString()),
        Entry(AppConfig.PREF_MUX_XUDP_MAX_INNER_CONNS, AppConfig.MUX_MAX_INNER_CONNS_DEFAULT.toString()),
        Entry(AppConfig.PREF_FRAGMENT_LENGTH, "50-100"),
        Entry(AppConfig.PREF_FRAGMENT_INTERVAL, "10-20"),
        Entry(AppConfig.PREF_FRAGMENT_MAXSPLIT, "10"),
        Entry(AppConfig.PREF_HYSTERIA2_HOP_INTERVAL, AppConfig.HYSTERIA2_HOP_INTERVAL_DEFAULT),
        Entry(AppConfig.PREF_OBSERVATORY_LEAST_PING_INTERVAL, AppConfig.OBSERVATORY_LEAST_PING_INTERVAL),
        Entry(AppConfig.PREF_OBSERVATORY_LEAST_LOAD_INTERVAL, AppConfig.OBSERVATORY_LEAST_LOAD_INTERVAL),
        Entry(AppConfig.PREF_OBSERVATORY_LEAST_LOAD_METHOD, AppConfig.OBSERVATORY_LEAST_LOAD_METHOD),
        Entry(AppConfig.PREF_OBSERVATORY_LEAST_LOAD_SAMPLING, AppConfig.OBSERVATORY_LEAST_LOAD_SAMPLING),
        Entry(AppConfig.PREF_OBSERVATORY_LEAST_LOAD_TIMEOUT, AppConfig.OBSERVATORY_LEAST_LOAD_TIMEOUT),
    )
}
