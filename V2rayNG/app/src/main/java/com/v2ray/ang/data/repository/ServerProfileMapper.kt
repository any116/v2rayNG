package com.v2ray.ang.data.repository

import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.DEFAULT_PORT
import com.v2ray.ang.AppConfig.HYSTERIA2_GECKO_MAX_PACKET_SIZE
import com.v2ray.ang.AppConfig.HYSTERIA2_GECKO_MIN_PACKET_SIZE
import com.v2ray.ang.AppConfig.HYSTERIA2_OBFS_GECKO
import com.v2ray.ang.AppConfig.HYSTERIA2_OBFS_NONE
import com.v2ray.ang.AppConfig.REALITY
import com.v2ray.ang.AppConfig.TLS
import com.v2ray.ang.AppConfig.WIREGUARD_LOCAL_ADDRESS_V4
import com.v2ray.ang.AppConfig.WIREGUARD_LOCAL_MTU
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_DB
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_LOCAL
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_S3
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_TEMPLATE
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.dto.profile.ChainMemberData
import com.v2ray.ang.dto.profile.ServerFormData
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.enums.routing.BalancerStrategyType
import com.v2ray.ang.extension.text.nullIfBlank
import com.v2ray.ang.util.MultiplexPolicy
import com.v2ray.ang.util.XdriveConfigValidator

internal fun ServerFormData.toProfileItem(initial: ProfileItem, configType: EConfigType): ProfileItem {
    val isVmess = configType == EConfigType.VMESS
    val isVless = configType == EConfigType.VLESS
    val isShadowsocks = configType == EConfigType.SHADOWSOCKS
    val isSocksOrHttp = configType == EConfigType.SOCKS || configType == EConfigType.HTTP
    val isWireguard = configType == EConfigType.WIREGUARD
    val isHysteria2 = configType == EConfigType.HYSTERIA2
    val isMasque = configType == EConfigType.MASQUE
    val isXdrive = network == NetworkType.XDRIVE.type
    val hysteria2Obfs = if (isHysteria2) {
        obfs.trim().lowercase().nullIfBlank()?.takeUnless { it == HYSTERIA2_OBFS_NONE }
    } else {
        null
    }
    val isGeckoObfs = hysteria2Obfs == HYSTERIA2_OBFS_GECKO

    return initial.copy(
        configType = configType,
        remarks = remarks,
        server = address,
        serverPort = port,
        password = if (isMasque && masqueWarpEnabled) null else password,
        method = when {
            isVmess || isShadowsocks -> method
            isVless -> encryption
            else -> null
        },
        flow = if (isVless && !isXdrive) flow else null,
        multiplex = if (MultiplexPolicy.supports(configType)) {
            when (multiplexMode) {
                "off" -> ProfileMultiplex(0, 0)
                "custom" -> ProfileMultiplex(
                    maxInnerConns = multiplexMaxInnerConns.toIntOrNull()
                        ?: AppConfig.MUX_MAX_INNER_CONNS_DEFAULT,
                    xudpMaxInnerConns = multiplexXudpMaxInnerConns.toIntOrNull()
                        ?: AppConfig.MUX_MAX_INNER_CONNS_DEFAULT,
                    xudpProxyUDP443 = multiplexUdp443,
                    maxReuseTimes = MultiplexPolicy.reuseTimes(multiplexMaxReuseTimes),
                    xudpMaxReuseTimes = MultiplexPolicy.reuseTimes(multiplexXudpMaxReuseTimes)
                )
                else -> null
            }
        } else {
            null
        },
        username = if (isSocksOrHttp || (isMasque && !masqueWarpEnabled)) username else null,
        secretKey = if (isWireguard) secretKey else null,
        publicKey = when {
            isWireguard -> publicKey
            streamSecurity == REALITY -> publicKeyReality
            else -> null
        },
        preSharedKey = if (isWireguard) preSharedKey else null,
        reserved = if (isWireguard) reserved else null,
        localAddress = if (isWireguard) localAddress else null,
        mtu = if (isWireguard) mtu.toIntOrNull() else null,
        remoteDNS = if (isWireguard || isMasque) remoteDNS.nullIfBlank() else null,
        obfs = hysteria2Obfs,
        obfsPassword = if (hysteria2Obfs != null) obfsPassword else null,
        minPacketSize = if (isGeckoObfs) minPacketSize.toIntOrNull() else null,
        maxPacketSize = if (isGeckoObfs) maxPacketSize.toIntOrNull() else null,
        portHopping = if (isHysteria2) portHopping else null,
        portHoppingInterval = if (isHysteria2) portHoppingInterval else null,
        bandwidthDown = if (isHysteria2) bandwidthDown else null,
        bandwidthUp = if (isHysteria2) bandwidthUp else null,
        network = if (isMasque) NetworkType.MASQUE.type else network,
        headerType = headerType,
        mode = mode.nullIfBlank(),
        xhttpMode = xhttpMode.nullIfBlank(),
        serviceName = serviceName.nullIfBlank(),
        authority = authority.nullIfBlank(),
        host = host,
        path = path,
        xhttpExtra = xhttpExtra.nullIfBlank(),
        masqueHeaders = if (isMasque) masqueHeaders.nullIfBlank() else null,
        masqueWarp = isMasque && masqueWarpEnabled,
        masqueWarpPrivateKey = if (isMasque && masqueWarpEnabled) masqueWarpPrivateKey.nullIfBlank() else null,
        masqueWarpPublicKey = if (isMasque && masqueWarpEnabled) masqueWarpPublicKey.nullIfBlank() else null,
        masqueWarpAddress = if (isMasque && masqueWarpEnabled) masqueWarpAddress.nullIfBlank() else null,
        endpoint = if (isXdrive) endpoint.nullIfBlank() else null,
        service = if (isXdrive) service.nullIfBlank() else null,
        secrets = if (isXdrive && XdriveConfigValidator.usesSecrets(service)) {
            secrets.trim().nullIfBlank()
        } else {
            null
        },
        template = if (isXdrive && service == XDRIVE_SERVICE_TEMPLATE) template.nullIfBlank() else null,
        s3 = if (isXdrive && service == XDRIVE_SERVICE_S3) s3.nullIfBlank() else null,
        db = if (isXdrive && service == XDRIVE_SERVICE_DB) db.nullIfBlank() else null,
        xdriveExtra = if (isXdrive) xdriveExtra.nullIfBlank() else null,
        finalMask = finalMask.nullIfBlank(),
        seed = seed.nullIfBlank(),
        kcpMtu = kcpMtu.toIntOrNull(),
        kcpTti = kcpTti.toIntOrNull(),
        browserDialerMode =
            if (network in listOf(NetworkType.WS.type, NetworkType.XHTTP.type))
                browserDialerMode.nullIfBlank() else null,
        security = if (isMasque) TLS else streamSecurity,
        sni = sni,
        insecure = if (isMasque) false else allowInsecure,
        fingerPrint = fingerPrint,
        alpn = alpn,
        shortId = shortId,
        spiderX = spiderX,
        mldsa65Verify = mldsa65Verify,
        echConfigList = echConfigList,
        verifyPeerCertByName = verifyPeerCertByName,
        pinnedCA256 = pinnedCA256
    )
}

internal fun ProfileItem.toServerFormData(): ServerFormData {
        val members = this.proxyChainProfiles
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.map { ChainMemberData(remarks = it) }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(ChainMemberData(), ChainMemberData())

        val groupType = this.policyGroupType?.toIntOrNull()?.toString() ?: "0"
        return ServerFormData(
            remarks = this.remarks,
            address = this.server.orEmpty(),
            port = this.serverPort ?: DEFAULT_PORT.toString(),
            password = this.password.orEmpty(),
            method = this.method.orEmpty(),
            flow = this.flow.orEmpty(),
            multiplexMode = when {
                this.multiplex == null -> "default"
                this.multiplex?.maxInnerConns == 0 && this.multiplex?.xudpMaxInnerConns == 0 -> "off"
                else -> "custom"
            },
            multiplexMaxInnerConns =
                (this.multiplex?.maxInnerConns ?: AppConfig.MUX_MAX_INNER_CONNS_DEFAULT).toString(),
            multiplexXudpMaxInnerConns =
                (this.multiplex?.xudpMaxInnerConns ?: AppConfig.MUX_MAX_INNER_CONNS_DEFAULT).toString(),
            multiplexMaxReuseTimes = this.multiplex?.maxReuseTimes?.toString().orEmpty(),
            multiplexXudpMaxReuseTimes = this.multiplex?.xudpMaxReuseTimes?.toString().orEmpty(),
            multiplexUdp443 = this.multiplex?.xudpProxyUDP443 ?: "reject",
            encryption = this.method.orEmpty(),
            username = this.username.orEmpty(),
            secretKey = this.secretKey.orEmpty(),
            publicKey = this.publicKey.orEmpty(),
            preSharedKey = this.preSharedKey.orEmpty(),
            reserved = this.reserved ?: "0,0,0",
            localAddress = this.localAddress ?: WIREGUARD_LOCAL_ADDRESS_V4,
            mtu = this.mtu?.toString() ?: WIREGUARD_LOCAL_MTU,
            remoteDNS = this.remoteDNS.orEmpty(),
            obfs = this.obfs?.trim()?.lowercase().nullIfBlank() ?: HYSTERIA2_OBFS_NONE,
            obfsPassword = this.obfsPassword.orEmpty(),
            minPacketSize = (this.minPacketSize ?: HYSTERIA2_GECKO_MIN_PACKET_SIZE).toString(),
            maxPacketSize = (this.maxPacketSize ?: HYSTERIA2_GECKO_MAX_PACKET_SIZE).toString(),
            portHopping = this.portHopping.orEmpty(),
            portHoppingInterval = this.portHoppingInterval.orEmpty(),
            bandwidthDown = this.bandwidthDown.orEmpty(),
            bandwidthUp = this.bandwidthUp.orEmpty(),
            network = this.network ?: NetworkType.TCP.type,
            headerType = this.headerType ?: "none",
            mode = this.mode.orEmpty(),
            xhttpMode = this.xhttpMode.orEmpty(),
            serviceName = this.serviceName.orEmpty(),
            authority = this.authority.orEmpty(),
            host = this.host.orEmpty(),
            path = this.path.orEmpty(),
            xhttpExtra = this.xhttpExtra.orEmpty(),
            masqueHeaders = this.masqueHeaders.orEmpty(),
            masqueWarpEnabled = this.masqueWarp,
            masqueWarpPrivateKey = this.masqueWarpPrivateKey.orEmpty(),
            masqueWarpPublicKey = this.masqueWarpPublicKey.orEmpty(),
            masqueWarpAddress = this.masqueWarpAddress.orEmpty(),
            endpoint = this.endpoint.orEmpty(),
            service = this.service ?: XDRIVE_SERVICE_LOCAL,
            secrets = this.secrets.orEmpty(),
            template = this.template.orEmpty(),
            s3 = this.s3.orEmpty(),
            db = this.db.orEmpty(),
            xdriveExtra = this.xdriveExtra.orEmpty(),
            finalMask = this.finalMask.orEmpty(),
            seed = this.seed.orEmpty(),
            kcpMtu = this.kcpMtu?.toString().orEmpty(),
            kcpTti = this.kcpTti?.toString().orEmpty(),
            browserDialerMode = this.browserDialerMode.orEmpty(),
            streamSecurity = if (this.configType == EConfigType.MASQUE) TLS else this.security.orEmpty(),
            sni = this.sni.orEmpty(),
            allowInsecure = this.insecure == true,
            fingerPrint = this.fingerPrint.orEmpty(),
            alpn = this.alpn.orEmpty(),
            publicKeyReality = this.publicKey.orEmpty(),
            shortId = this.shortId.orEmpty(),
            spiderX = this.spiderX.orEmpty(),
            mldsa65Verify = this.mldsa65Verify.orEmpty(),
            echConfigList = this.echConfigList.orEmpty(),
            verifyPeerCertByName = this.verifyPeerCertByName.orEmpty(),
            pinnedCA256 = this.pinnedCA256.orEmpty(),
            groupType = groupType,
            groupSubId = this.policyGroupSubscriptionId.orEmpty(),
            groupFilter = this.policyGroupFilter.orEmpty(),
            groupTestOutbounds = this.policyGroupTestOutbounds != false ||
                    !BalancerStrategyType.from(groupType).supportsObservatory,
            groupFallbackTag = this.policyGroupFallbackTag.orEmpty(),
            chainMembers = members
        )
    }
