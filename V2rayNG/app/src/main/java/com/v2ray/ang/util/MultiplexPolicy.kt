package com.v2ray.ang.util

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.dto.core.MultiplexConfig
import com.v2ray.ang.dto.profile.ProfileMultiplexData
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType

/**
 * Single boundary between app preferences and Xray's native Multiplex pools.
 *
 * Xray's JSON field names are declared once in [MultiplexConfig]; every pool clamp, transport
 * exception and default lives here. Unknown JSON keys are ignored by Xray, so a stale name
 * would silently disable Multiplex.
 */
object MultiplexPolicy {
    /** Raw Xray tokens for `xudpProxyUDP443`; the UI shows them untranslated. */
    const val UDP443_REJECT = "reject"
    const val UDP443_ALLOW = "allow"
    const val UDP443_SKIP = "skip"

    fun supports(type: EConfigType): Boolean = type == EConfigType.VLESS || type == EConfigType.VMESS

    /** Blank, negative and out-of-range pool sizes fall back to the default. */
    fun maxInnerConns(value: String?): Int = value?.trim()?.toIntOrNull()
        ?.takeIf { it in AppConfig.MUX_MAX_INNER_CONNS_RANGE }
        ?: AppConfig.MUX_MAX_INNER_CONNS_DEFAULT

    /** Blank, 0 and out-of-range reuse limits keep Xray's own 1024 by staying out of the JSON. */
    fun reuseTimes(value: String?): Int? = value?.trim()?.toIntOrNull()
        ?.takeIf { it in AppConfig.MUX_REUSE_TIMES_RANGE }
        ?.takeIf { it > 0 }

    fun resolve(
        profile: ProfileItem,
        enabled: Boolean,
        defaults: ProfileMultiplex
    ): MultiplexConfig? = resolve(
        profile.configType,
        profile.network,
        profile.multiplex,
        profile.flow,
        enabled,
        defaults
    )

    /**
     * Shared by runtime generation and the editor preview so transport exceptions stay identical.
     * XTLS Vision owns the TLS record stream, so Xray only accepts the XUDP pool for a Flow profile.
     */
    fun resolve(
        type: EConfigType,
        network: String?,
        override: ProfileMultiplex?,
        flow: String?,
        enabled: Boolean,
        defaults: ProfileMultiplex
    ): MultiplexConfig? {
        if (!supports(type)) return null
        val xdrive = network == NetworkType.XDRIVE.type
        if (override == null && !xdrive && (!enabled || network == NetworkType.XHTTP.type)) return null
        var pools = normalize(override ?: defaults)
        if (type == EConfigType.VLESS && !flow.isNullOrBlank() && !xdrive) {
            pools = pools.copy(maxInnerConns = 0, maxReuseTimes = null)
        }
        if (xdrive) {
            // Xray enforces a TCP pool on XDRIVE, a minimum of 128, and forbids UDP/443 skip.
            pools = pools.copy(
                maxInnerConns = pools.maxInnerConns.coerceAtLeast(AppConfig.MUX_XDRIVE_MIN_INNER_CONNS),
                xudpMaxInnerConns = if (pools.xudpMaxInnerConns > 0) {
                    pools.xudpMaxInnerConns.coerceAtLeast(AppConfig.MUX_XDRIVE_MIN_INNER_CONNS)
                } else {
                    0
                },
                xudpProxyUDP443 = pools.xudpProxyUDP443.takeUnless { it == "skip" } ?: "reject"
            )
        }
        return pools.takeUnless { it.maxInnerConns == 0 && it.xudpMaxInnerConns == 0 }?.toConfig(xdrive)
    }

    /** Keeps editor previews on the immutable DTO boundary without exposing persistence values to UI. */
    fun resolve(
        type: EConfigType,
        network: String?,
        override: ProfileMultiplexData?,
        flow: String?,
        enabled: Boolean,
        defaults: ProfileMultiplexData
    ): ProfileMultiplexData? = resolve(
        type,
        network,
        override?.toProfileMultiplex(),
        flow,
        enabled,
        defaults.toProfileMultiplex()
    )?.let {
        ProfileMultiplexData(
            maxInnerConns = it.maxInnerConns ?: 0,
            xudpMaxInnerConns = it.xudpMaxInnerConns ?: 0,
            xudpProxyUDP443 = it.xudpProxyUDP443 ?: "reject",
            maxReuseTimes = it.maxReuseTimes,
            xudpMaxReuseTimes = it.xudpMaxReuseTimes
        )
    }

    /** Xray defaults an omitted reuse limit to 1024, so an untouched field stays out of the JSON. */
    private fun ProfileMultiplex.toConfig(xdrive: Boolean): MultiplexConfig = MultiplexConfig(
        maxInnerConns = maxInnerConns,
        xudpMaxInnerConns = xudpMaxInnerConns,
        xudpProxyUDP443 = xudpProxyUDP443,
        // XDRIVE pins every pool's reuse limit to 65535 itself, so neither value is sent for it.
        maxReuseTimes = maxReuseTimes?.takeIf { it > 0 }?.takeUnless { xdrive },
        xudpMaxReuseTimes = xudpMaxReuseTimes?.takeIf { it > 0 }?.takeUnless { xdrive }
    )

    private fun ProfileMultiplexData.toProfileMultiplex() = ProfileMultiplex(
        maxInnerConns = maxInnerConns,
        xudpMaxInnerConns = xudpMaxInnerConns,
        xudpProxyUDP443 = xudpProxyUDP443,
        maxReuseTimes = maxReuseTimes,
        xudpMaxReuseTimes = xudpMaxReuseTimes
    )

    private fun normalize(value: ProfileMultiplex): ProfileMultiplex = ProfileMultiplex(
        maxInnerConns = value.maxInnerConns.takeIf { it in AppConfig.MUX_MAX_INNER_CONNS_RANGE }
            ?: AppConfig.MUX_MAX_INNER_CONNS_DEFAULT,
        xudpMaxInnerConns = value.xudpMaxInnerConns.takeIf { it in AppConfig.MUX_MAX_INNER_CONNS_RANGE }
            ?: AppConfig.MUX_MAX_INNER_CONNS_DEFAULT,
        xudpProxyUDP443 = value.xudpProxyUDP443.takeIf { it in setOf("allow", "reject", "skip") } ?: "reject",
        maxReuseTimes = value.maxReuseTimes?.takeIf { it in AppConfig.MUX_REUSE_TIMES_RANGE },
        xudpMaxReuseTimes = value.xudpMaxReuseTimes?.takeIf { it in AppConfig.MUX_REUSE_TIMES_RANGE }
    )
}
