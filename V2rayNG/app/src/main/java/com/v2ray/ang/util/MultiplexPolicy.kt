package com.v2ray.ang.util

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.dto.profile.ProfileMultiplexData
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType

/** Pure compatibility boundary between legacy app defaults and Xray's native Multiplex pools. */
object MultiplexPolicy {
    fun supports(type: EConfigType): Boolean = type == EConfigType.VLESS || type == EConfigType.VMESS

    /** The old -1 sentinel meant disabled, not the new zero-valued pool. */
    fun legacyConcurrency(value: String?): Int = value?.toIntOrNull()
        ?.takeIf { it in -1..AppConfig.MUX_CONCURRENCY_RANGE.last }
        ?.coerceAtLeast(0) ?: AppConfig.MUX_CONCURRENCY_DEFAULT

    fun resolve(profile: ProfileItem, enabled: Boolean, defaults: ProfileMultiplex): ProfileMultiplex? =
        resolve(profile.configType, profile.network, profile.multiplex, enabled, defaults)

    /** Shared by runtime generation and the editor preview so transport exceptions stay identical. */
    fun resolve(
        type: EConfigType,
        network: String?,
        override: ProfileMultiplex?,
        enabled: Boolean,
        defaults: ProfileMultiplex
    ): ProfileMultiplex? {
        if (!supports(type)) return null
        val xdrive = network == NetworkType.XDRIVE.type
        if (override == null && !xdrive && (!enabled || network == NetworkType.XHTTP.type)) return null
        var pools = normalize(override ?: defaults)
        if (xdrive) {
            // Xray enforces a TCP pool on XDRIVE, a minimum of 128, and forbids UDP/443 skip.
            pools = pools.copy(
                concurrency = pools.concurrency.coerceAtLeast(128),
                xudpConcurrency = if (pools.xudpConcurrency > 0) pools.xudpConcurrency.coerceAtLeast(128) else 0,
                xudpProxyUDP443 = pools.xudpProxyUDP443.takeUnless { it == "skip" } ?: "reject"
            )
        }
        return pools.takeUnless { it.concurrency == 0 && it.xudpConcurrency == 0 }
    }

    /** Keeps editor previews on the immutable DTO boundary without exposing persistence values to UI. */
    fun resolve(
        type: EConfigType,
        network: String?,
        override: ProfileMultiplexData?,
        enabled: Boolean,
        defaults: ProfileMultiplexData
    ): ProfileMultiplexData? = resolve(
        type,
        network,
        override?.toProfileMultiplex(),
        enabled,
        defaults.toProfileMultiplex()
    )?.toProfileMultiplexData()

    private fun ProfileMultiplexData.toProfileMultiplex() = ProfileMultiplex(
        concurrency = concurrency,
        xudpConcurrency = xudpConcurrency,
        xudpProxyUDP443 = xudpProxyUDP443
    )

    private fun ProfileMultiplex.toProfileMultiplexData() = ProfileMultiplexData(
        concurrency = concurrency,
        xudpConcurrency = xudpConcurrency,
        xudpProxyUDP443 = xudpProxyUDP443
    )

    private fun normalize(value: ProfileMultiplex): ProfileMultiplex = ProfileMultiplex(
        concurrency = value.concurrency.takeIf { it in AppConfig.MUX_CONCURRENCY_RANGE }
            ?: AppConfig.MUX_CONCURRENCY_DEFAULT,
        xudpConcurrency = value.xudpConcurrency.takeIf { it in AppConfig.MUX_CONCURRENCY_RANGE }
            ?: AppConfig.MUX_CONCURRENCY_DEFAULT,
        xudpProxyUDP443 = value.xudpProxyUDP443.takeIf { it in setOf("allow", "reject", "skip") } ?: "reject"
    )
}
