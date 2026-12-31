package com.v2ray.ang.dto.profile

import androidx.compose.runtime.Immutable
import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.DEFAULT_PORT
import com.v2ray.ang.AppConfig.HYSTERIA2_GECKO_MAX_PACKET_SIZE
import com.v2ray.ang.AppConfig.HYSTERIA2_GECKO_MIN_PACKET_SIZE
import com.v2ray.ang.AppConfig.HYSTERIA2_OBFS_NONE
import com.v2ray.ang.AppConfig.WIREGUARD_LOCAL_ADDRESS_V4
import com.v2ray.ang.AppConfig.WIREGUARD_LOCAL_MTU
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_LOCAL
import com.v2ray.ang.enums.profile.NetworkType
import java.util.UUID

@Immutable
data class ChainMemberData(val id: String = UUID.randomUUID().toString(), val remarks: String = "")

@Immutable
data class ServerFormData(
    val remarks: String = "",
    val address: String = "",
    val port: String = DEFAULT_PORT.toString(),
    val password: String = "",
    val method: String = "",
    val flow: String = "",
    val encryption: String = "",
    val multiplexMode: String = "default",
    val multiplexMaxInnerConns: String = AppConfig.MUX_MAX_INNER_CONNS_DEFAULT.toString(),
    val multiplexXudpMaxInnerConns: String = AppConfig.MUX_MAX_INNER_CONNS_DEFAULT.toString(),
    val multiplexMaxReuseTimes: String = "",
    val multiplexXudpMaxReuseTimes: String = "",
    val multiplexUdp443: String = "reject",
    val username: String = "",
    val secretKey: String = "",
    val publicKey: String = "",
    val preSharedKey: String = "",
    val reserved: String = "0,0,0",
    val localAddress: String = WIREGUARD_LOCAL_ADDRESS_V4,
    val mtu: String = WIREGUARD_LOCAL_MTU,
    val remoteDNS: String = "",
    val obfs: String = HYSTERIA2_OBFS_NONE,
    val obfsPassword: String = "",
    val minPacketSize: String = HYSTERIA2_GECKO_MIN_PACKET_SIZE.toString(),
    val maxPacketSize: String = HYSTERIA2_GECKO_MAX_PACKET_SIZE.toString(),
    val portHopping: String = "",
    val portHoppingInterval: String = "",
    val bandwidthDown: String = "",
    val bandwidthUp: String = "",
    val network: String = NetworkType.TCP.type,
    val headerType: String = "none",
    val host: String = "",
    val path: String = "",
    val xhttpExtra: String = "",
    val masqueHeaders: String = "",
    val masqueWarpEnabled: Boolean = false,
    val masqueWarpPrivateKey: String = "",
    val masqueWarpPublicKey: String = "",
    val masqueWarpAddress: String = "",
    val endpoint: String = "",
    val service: String = XDRIVE_SERVICE_LOCAL,
    val secrets: String = "",
    val template: String = "",
    val s3: String = "",
    val db: String = "",
    val xdriveExtra: String = "",
    val finalMask: String = "",
    val kcpMtu: String = "",
    val kcpTti: String = "",
    val browserDialerMode: String = "",
    val streamSecurity: String = "",
    val sni: String = "",
    val allowInsecure: Boolean = false,
    val fingerPrint: String = "",
    val alpn: String = "",
    val publicKeyReality: String = "",
    val shortId: String = "",
    val spiderX: String = "",
    val mldsa65Verify: String = "",
    val echConfigList: String = "",
    val verifyPeerCertByName: String = "",
    val pinnedCA256: String = "",
    val groupType: String = "0",
    val groupSubId: String = "",
    val groupFilter: String = "",
    val groupTestOutbounds: Boolean = true,
    val groupFallbackTag: String = "",
    val chainMembers: List<ChainMemberData> = listOf(ChainMemberData(), ChainMemberData()),
    val mode: String = "",
    val xhttpMode: String = "",
    val serviceName: String = "",
    val authority: String = "",
    val seed: String = ""
)
