package com.v2ray.ang.dto.profile

/** Immutable multiplex settings shared by the editor UI and repository boundary. */
data class ProfileMultiplexData(
    val concurrency: Int,
    val xudpConcurrency: Int,
    val xudpProxyUDP443: String = "reject"
)
