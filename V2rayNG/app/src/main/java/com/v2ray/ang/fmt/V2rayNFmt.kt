package com.v2ray.ang.fmt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.dto.share.V2rayNShareItem
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.enums.routing.BalancerStrategyType
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.MultiplexPolicy
import com.v2ray.ang.util.Utils

private val SUPPORTED_V2RAYN_TYPES = setOf(1, 3, 4, 5, 6, 7, 9, 10, 14, 101, 102)

object V2rayNFmt : FmtBase() {
    /** Cross-entry references need only ID/remark pairs; full share objects stay in the import spool. */
    internal class Accumulator(private val filter: Regex? = null) {
        private data class Reference(val remarks: String?, val canBeHop: Boolean)

        private val referencesById = linkedMapOf<String, Reference>()

        fun add(str: String): V2rayNShareItem? = V2rayNFmt.parseShareItem(str)?.takeIf { add(it) }

        fun add(item: V2rayNShareItem): Boolean {
            val id = item.IndexId?.takeIf { it.isNotBlank() }
            if (id != null && referencesById.containsKey(id)) return false
            val type = item.ConfigType ?: return false
            if (type !in SUPPORTED_V2RAYN_TYPES) return false
            if (!matchesFilter(item)) return false
            if (id != null) {
                referencesById[id] = Reference(item.Remarks, type != 101 && type != 102)
            }
            return true
        }

        fun profile(item: V2rayNShareItem, subId: String): ProfileItem? {
            val type = item.ConfigType ?: return null
            if (type !in SUPPORTED_V2RAYN_TYPES || !matchesFilter(item)) return null
            val profile = item.toProfileItem(subId)
            val children = item.ProtoExtraObj?.ChildItems?.takeIf { it.isNotBlank() } ?: return profile
            if (profile.configType != EConfigType.POLICYGROUP && profile.configType != EConfigType.PROXYCHAIN) {
                return profile
            }
            val childIds = children.split(',').map(String::trim)
            val members = childIds.map { referencesById[it] ?: return null }
            if (members.any { !it.canBeHop }) return null
            val remarks = members.map { it.remarks?.takeIf(String::isNotBlank) ?: return null }
            when (profile.configType) {
                EConfigType.POLICYGROUP -> {
                    profile.policyGroupFilter = remarks.distinct()
                        .joinToString("|", "^(", ")$") { Regex.escape(it) }
                }
                EConfigType.PROXYCHAIN -> {
                    if (remarks.size < 2 || remarks.distinct().size != remarks.size
                        || remarks.any { it.contains(',') || it != it.trim() }
                    ) return null
                    profile.proxyChainProfiles = remarks.joinToString(",")
                }
                else -> Unit
            }
            return profile
        }

        private fun matchesFilter(item: V2rayNShareItem): Boolean {
            val remarks = item.Remarks.orEmpty()
            return filter == null || remarks.isBlank() || filter.containsMatchIn(remarks)
        }
    }

    private fun parseShareItem(str: String): V2rayNShareItem? = try {
        JsonUtil.fromJson(Utils.decode(str.substringAfterLast('/')), V2rayNShareItem::class.java)
    } catch (e: Exception) {
        LogUtil.e(AppConfig.TAG, "Failed to parse V2rayN share item", e)
        null
    }
}

internal fun V2rayNShareItem.toProfileItem(subId: String = "self"): ProfileItem {
    val configType = when (ConfigType) {
        1 -> EConfigType.VMESS
        2 -> EConfigType.CUSTOM
        3 -> EConfigType.SHADOWSOCKS
        4 -> EConfigType.SOCKS
        5 -> EConfigType.VLESS
        6 -> EConfigType.TROJAN
        7 -> EConfigType.HYSTERIA2
        9 -> EConfigType.WIREGUARD
        10 -> EConfigType.HTTP
        14 -> EConfigType.MASQUE
        101 -> EConfigType.POLICYGROUP
        102 -> EConfigType.PROXYCHAIN
        else -> error("Unknown ConfigType: $ConfigType")
    }
    val network = when {
        configType == EConfigType.HYSTERIA2 -> "hysteria"
        configType == EConfigType.MASQUE -> NetworkType.MASQUE.type
        else -> when (Network) {
            "raw", NetworkType.MASQUE.type -> NetworkType.TCP.type
            else -> NetworkType.fromString(Network).type
        }
    }
    return ProfileItem(
        guid = Utils.getUuid(),
        configType = configType,
        remarks = Remarks.orEmpty(),
        server = Address.orEmpty(),
        serverPort = Port.toString(),
        password = Password.orEmpty(),
        method = when (configType) {
            EConfigType.VMESS -> ProtoExtraObj?.VmessSecurity.orEmpty()
            EConfigType.SHADOWSOCKS -> ProtoExtraObj?.SsMethod.orEmpty()
            EConfigType.VLESS -> ProtoExtraObj?.VlessEncryption.orEmpty()
            else -> null
        },
        flow = ProtoExtraObj?.Flow.orEmpty(),
        multiplex = if (MultiplexPolicy.supports(configType)) MuxExtraObj?.Xray?.toProfileMultiplex() else null,
        username = Username.orEmpty(),
        network = network,
        headerType = when (network) {
            NetworkType.TCP.type -> TransportExtraObj?.RawHeaderType
            NetworkType.KCP.type -> TransportExtraObj?.KcpHeaderType
            else -> null
        },
        host = TransportExtraObj?.Host,
        path = if (configType == EConfigType.MASQUE) ProtoExtraObj?.MasquePath else TransportExtraObj?.Path,
        masqueHeaders = ProtoExtraObj?.MasqueHeaders,
        seed = TransportExtraObj?.KcpSeed,
        kcpMtu = TransportExtraObj?.KcpMtu,
        mode = TransportExtraObj?.GrpcMode,
        serviceName = TransportExtraObj?.GrpcServiceName,
        authority = TransportExtraObj?.GrpcAuthority,
        xhttpMode = TransportExtraObj?.XhttpMode,
        xhttpExtra = TransportExtraObj?.XhttpExtra,
        finalMask = Finalmask,
        security = if (configType == EConfigType.MASQUE) "tls" else StreamSecurity,
        sni = Sni,
        alpn = Alpn,
        fingerPrint = Fingerprint,
        insecure = if (configType == EConfigType.MASQUE) false else AllowInsecure?.toBoolean(),
        echConfigList = EchConfigList,
        verifyPeerCertByName = VerifyPeerCertByName,
        pinnedCA256 = CertSha,
        publicKey = if (configType == EConfigType.WIREGUARD) ProtoExtraObj?.WgPublicKey ?: PublicKey else PublicKey,
        shortId = ShortId,
        spiderX = SpiderX,
        mldsa65Verify = Mldsa65Verify,
        secretKey = if (configType == EConfigType.WIREGUARD) Password else null,
        preSharedKey = ProtoExtraObj?.WgPresharedKey,
        localAddress = ProtoExtraObj?.WgInterfaceAddress,
        reserved = ProtoExtraObj?.WgReserved,
        mtu = ProtoExtraObj?.WgMtu,
        remoteDNS = ProtoExtraObj?.WgDns,
        obfs = if (!ProtoExtraObj?.SalamanderPass.isNullOrEmpty()) AppConfig.HYSTERIA2_OBFS_SALAMANDER else null,
        obfsPassword = ProtoExtraObj?.SalamanderPass,
        portHopping = ProtoExtraObj?.Ports,
        portHoppingInterval = ProtoExtraObj?.HopInterval,
        bandwidthDown = ProtoExtraObj?.DownMbps?.takeIf { it > 0 }?.let { "${it}Mbps" },
        bandwidthUp = ProtoExtraObj?.UpMbps?.takeIf { it > 0 }?.let { "${it}Mbps" },
        policyGroupType = when (ProtoExtraObj?.MultipleLoad) {
            2 -> BalancerStrategyType.RANDOM.policyGroupType
            3 -> BalancerStrategyType.ROUND_ROBIN.policyGroupType
            4 -> BalancerStrategyType.LEAST_LOAD.policyGroupType
            else -> BalancerStrategyType.LEAST_PING.policyGroupType
        },
        policyGroupSubscriptionId = if (ProtoExtraObj?.SubChildItems == "self") subId else null,
        policyGroupFilter = ProtoExtraObj?.Filter
    )
}

/**
 * v2rayN shares Multiplex as `MuxExtraObj.Xray`. `Enabled = false` maps to an explicit
 * off override so the app defaults do not turn it back on; a missing object keeps inheriting.
 * v2rayN writes 0 for a pool the user never customised, so `Enabled = true` with both pools 0
 * falls back to the app defaults instead of turning Multiplex off.
 */
private fun V2rayNShareItem.V2rayNMuxExtraShareItem.Mux4Ray.toProfileMultiplex(): ProfileMultiplex? = when (Enabled) {
    true -> {
        val tcp = MaxInnerConns?.takeIf { it > 0 }
        val udp = XudpMaxInnerConns?.takeIf { it > 0 }
        val fallback = if (tcp == null && udp == null) AppConfig.MUX_MAX_INNER_CONNS_DEFAULT else 0
        ProfileMultiplex(
            maxInnerConns = tcp ?: fallback,
            xudpMaxInnerConns = udp ?: fallback,
            xudpProxyUDP443 = XudpProxyUDP443?.takeIf { it in setOf("reject", "allow", "skip") } ?: "reject",
            maxReuseTimes = MaxReuseTimes?.takeIf { it > 0 },
            xudpMaxReuseTimes = XudpMaxReuseTimes?.takeIf { it > 0 }
        )
    }
    false -> ProfileMultiplex(0, 0)
    null -> null
}
