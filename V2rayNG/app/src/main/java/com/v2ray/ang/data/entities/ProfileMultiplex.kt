package com.v2ray.ang.data.entities

/**
 * Null on ProfileItem inherits app defaults; two zero pools explicitly disable Multiplex.
 * A zero pool is off, matching Xray's native Multiplex; null reuse times keep Xray's 1024.
 */
data class ProfileMultiplex(
    val maxInnerConns: Int = 0,
    val xudpMaxInnerConns: Int = 0,
    val xudpProxyUDP443: String = "reject",
    val maxReuseTimes: Int? = null,
    val xudpMaxReuseTimes: Int? = null,
)
