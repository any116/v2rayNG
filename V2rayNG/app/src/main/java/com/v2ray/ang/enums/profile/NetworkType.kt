package com.v2ray.ang.enums.profile

enum class NetworkType(val type: String) {
    TCP("tcp"),
    KCP("kcp"),
    WS("ws"),
    HTTP_UPGRADE("httpupgrade"),
    XHTTP("xhttp"),
    HTTP("http"),
    H2("h2"),
    XDRIVE("xdrive"),
    MASQUE("masque"),
    GRPC("grpc"),
    HYSTERIA("hysteria");

    companion object {
        fun fromString(type: String?): NetworkType = entries.firstOrNull { it.type == type } ?: TCP
    }
}
