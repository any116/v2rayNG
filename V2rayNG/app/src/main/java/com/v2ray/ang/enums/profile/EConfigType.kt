package com.v2ray.ang.enums.profile

import com.v2ray.ang.AppConfig

enum class EConfigType(val value: Int, val protocolScheme: String) {
    VMESS(1, AppConfig.VMESS),
    CUSTOM(2, AppConfig.CUSTOM),
    SHADOWSOCKS(3, AppConfig.SHADOWSOCKS),
    SOCKS(4, AppConfig.SOCKS),
    VLESS(5, AppConfig.VLESS),
    TROJAN(6, AppConfig.TROJAN),
    WIREGUARD(7, AppConfig.WIREGUARD),
    HYSTERIA2(9, AppConfig.HYSTERIA2),
    HYSTERIA(900, AppConfig.HYSTERIA),
    HTTP(10, AppConfig.HTTP),
    MASQUE(14, AppConfig.MASQUE),
    POLICYGROUP(101, AppConfig.CUSTOM),
    PROXYCHAIN(102, AppConfig.CUSTOM),
    CUSTOM_OUTBOUND(103, AppConfig.CUSTOM);

    val requiresRawConfig: Boolean get() = this == CUSTOM || this == CUSTOM_OUTBOUND

    val isComplex: Boolean get() = requiresRawConfig || this == POLICYGROUP || this == PROXYCHAIN

    companion object {
        val complexTypeValues: List<Int> = entries.filter { it.isComplex }.map { it.value }

        private val byValue = entries.associateBy { it.value }

        fun fromInt(value: Int): EConfigType? = byValue[value]
    }
}
