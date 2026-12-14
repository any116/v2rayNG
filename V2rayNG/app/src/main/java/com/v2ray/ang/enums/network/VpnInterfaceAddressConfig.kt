package com.v2ray.ang.enums.network

enum class VpnInterfaceAddressConfig(
    val index: Int,
    val displayName: String,
    val ipv4Client: String,
    val ipv6Client: String
) {
    OPTION_1(0, "10.10.14.x", "10.10.14.1", "fc00::10:10:14:1"),
    OPTION_2(1, "10.1.0.x", "10.1.0.1", "fc00::10:1:0:1"),
    OPTION_3(2, "10.0.0.x", "10.0.0.1", "fc00::10:0:0:1"),
    OPTION_4(3, "172.31.0.x", "172.31.0.1", "fc00::172:31:0:1"),
    OPTION_5(4, "172.20.0.x", "172.20.0.1", "fc00::172:20:0:1"),
    OPTION_6(5, "172.16.0.x", "172.16.0.1", "fc00::172:16:0:1"),
    OPTION_7(6, "192.168.100.x", "192.168.100.1", "fc00::192:168:100:1");

    companion object {
        fun fromIndex(index: Int?): VpnInterfaceAddressConfig = entries.firstOrNull { it.index == index } ?: OPTION_1
    }
}
