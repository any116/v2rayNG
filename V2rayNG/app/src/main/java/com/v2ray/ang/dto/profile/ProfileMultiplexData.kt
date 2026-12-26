package com.v2ray.ang.dto.profile

/** Immutable multiplex settings shared by the editor UI and repository boundary. */
data class ProfileMultiplexData(
    val maxInnerConns: Int,
    val xudpMaxInnerConns: Int,
    val xudpProxyUDP443: String = "reject",
    val maxReuseTimes: Int? = null,
    val xudpMaxReuseTimes: Int? = null
)
