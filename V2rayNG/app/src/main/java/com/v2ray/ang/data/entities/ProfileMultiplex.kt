package com.v2ray.ang.data.entities

/**
 * Null on ProfileItem inherits app defaults; two zero pools explicitly disable Multiplex.
 * Missing JSON pool fields must default to zero, matching Xray (not the editor preset of eight).
 */
data class ProfileMultiplex(
    val concurrency: Int = 0,
    val xudpConcurrency: Int = 0,
    val xudpProxyUDP443: String = "reject"
)
