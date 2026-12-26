package com.v2ray.ang.dto.core

/**
 * Xray VLESS/VMess `settings.multiplex`: the native Multiplex pools.
 *
 * Field names must match `infra/conf.MultiplexConfig` exactly; Xray silently ignores
 * unknown keys, so a renamed field would disable Multiplex without any error.
 * Null members are omitted, which keeps Xray's own defaults (pool off, reuse 1024).
 */
data class MultiplexConfig(
    val maxInnerConns: Int? = null,
    val xudpMaxInnerConns: Int? = null,
    val xudpProxyUDP443: String? = null,
    val maxReuseTimes: Int? = null,
    val xudpMaxReuseTimes: Int? = null,
)
