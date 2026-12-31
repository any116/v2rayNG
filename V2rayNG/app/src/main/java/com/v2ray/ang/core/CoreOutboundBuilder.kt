package com.v2ray.ang.core

import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.data.settings.Prefs
import com.v2ray.ang.dto.core.V2rayConfig.OutboundBean
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.extension.text.nullIfBlank
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.MultiplexPolicy
import com.v2ray.ang.util.RootCertificateManager
import com.v2ray.ang.util.Utils
import com.v2ray.ang.util.XdriveConfigValidator

/**
 * Centralizes ProfileItem -> OutboundBean conversion.
 * Most protocol builders mirror the previous *Fmt.toOutbound behavior.
 */
object CoreOutboundBuilder {

    /** Dispatches a profile to protocol-specific outbound builder. */
    fun convert(profileItem: ProfileItem): OutboundBean? {
        val port = profileItem.serverPort?.toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        if (profileItem.network == NetworkType.XDRIVE.type && !isUsableXdriveProfile(profileItem)) {
            LogUtil.w(AppConfig.TAG, "Skipping invalid XDRIVE profile '${profileItem.remarks}'")
            return null
        }
        val outbound = when (profileItem.configType) {
            EConfigType.VMESS -> toOutboundVmess(profileItem, port)
            EConfigType.SHADOWSOCKS -> toOutboundShadowsocks(profileItem, port)
            EConfigType.SOCKS -> toOutboundSocks(profileItem, port)
            EConfigType.VLESS -> toOutboundVless(profileItem, port)
            EConfigType.TROJAN -> toOutboundTrojan(profileItem, port)
            EConfigType.WIREGUARD -> toOutboundWireguard(profileItem, port)
            EConfigType.HYSTERIA2 -> toOutboundHysteria2(profileItem, port)
            EConfigType.MASQUE -> toOutboundMasque(profileItem, port)
            EConfigType.HTTP -> toOutboundHttp(profileItem, port)
            else -> null
        }

        outbound ?: return null
        if (profileItem.network == NetworkType.XDRIVE.type && outbound.streamSettings?.xdriveSettings == null) {
            LogUtil.w(AppConfig.TAG, "Skipping XDRIVE profile with invalid Extra")
            return null
        }
        outbound.settings?.multiplex = MultiplexPolicy.resolve(
            profileItem,
            Prefs.bool(AppConfig.PREF_MUX_ENABLED, false),
            ProfileMultiplex(
                maxInnerConns = MultiplexPolicy.maxInnerConns(
                    Prefs.string(AppConfig.PREF_MUX_MAX_INNER_CONNS)
                ),
                xudpMaxInnerConns = MultiplexPolicy.maxInnerConns(
                    Prefs.string(AppConfig.PREF_MUX_XUDP_MAX_INNER_CONNS)
                ),
                xudpProxyUDP443 = Prefs.string(AppConfig.PREF_MUX_XUDP_PROXY_UDP443, "reject") ?: "reject",
                maxReuseTimes = MultiplexPolicy.reuseTimes(
                    Prefs.string(AppConfig.PREF_MUX_MAX_REUSE_TIMES)
                ),
                xudpMaxReuseTimes = MultiplexPolicy.reuseTimes(
                    Prefs.string(AppConfig.PREF_MUX_XUDP_MAX_REUSE_TIMES)
                )
            )
        )
        return outbound
    }

    private fun isUsableXdriveProfile(profileItem: ProfileItem): Boolean {
        if (profileItem.configType != EConfigType.VLESS) return false
        if (profileItem.method.isNullOrBlank() || profileItem.method.equals("none", ignoreCase = true)) return false
        if (!profileItem.flow.isNullOrBlank() || profileItem.security == AppConfig.REALITY) return false

        val service = profileItem.service ?: return false
        val h3 = XdriveConfigValidator.usesH3(profileItem.security, profileItem.alpn)
        if (!XdriveConfigValidator.isValidFinalMask(
                profileItem.finalMask, h3, service == AppConfig.XDRIVE_SERVICE_GOOGLE_DRIVE
            )) {
            return false
        }
        if (service !in XdriveConfigValidator.services) return false
        if (service != AppConfig.XDRIVE_SERVICE_TEMPLATE && profileItem.endpoint.isNullOrBlank()) return false

        val credentials = if (XdriveConfigValidator.usesSecrets(service)) {
            XdriveConfigValidator.parseSecrets(profileItem.secrets) ?: return false
        } else {
            emptyList()
        }
        return when (service) {
            AppConfig.XDRIVE_SERVICE_GOOGLE_DRIVE -> XdriveConfigValidator.isValidGoogleDriveSecrets(credentials)
            AppConfig.XDRIVE_SERVICE_S3 -> XdriveConfigValidator.isValidS3Endpoint(profileItem.endpoint) &&
                XdriveConfigValidator.isValidS3(profileItem.s3) &&
                XdriveConfigValidator.isValidS3Secrets(credentials)
            AppConfig.XDRIVE_SERVICE_DB -> {
                val type = XdriveConfigValidator.dbType(profileItem.endpoint) ?: return false
                XdriveConfigValidator.isValidDb(type, profileItem.db) &&
                    XdriveConfigValidator.isValidDbSecrets(type, credentials)
            }
            AppConfig.XDRIVE_SERVICE_TEMPLATE -> XdriveConfigValidator.isValidTemplate(profileItem.template)
            else -> true
        }
    }

    /** Creates an initial outbound template for a protocol type. */
    fun createInitOutbound(configType: EConfigType): OutboundBean? {
        return when (configType) {
            EConfigType.VMESS,
            EConfigType.VLESS,
            EConfigType.SHADOWSOCKS,
            EConfigType.SOCKS,
            EConfigType.HTTP,
            EConfigType.TROJAN,
            EConfigType.MASQUE -> OutboundBean(
                protocol = configType.name.lowercase(),
                settings = OutboundBean.OutSettingsBean(),
                streamSettings = OutboundBean.StreamSettingsBean()
            )

            EConfigType.WIREGUARD -> OutboundBean(
                protocol = configType.name.lowercase(),
                settings = OutboundBean.OutSettingsBean(
                    secretKey = "",
                    peers = listOf(OutboundBean.OutSettingsBean.WireGuardBean())
                )
            )

            EConfigType.HYSTERIA,
            EConfigType.HYSTERIA2 -> OutboundBean(
                protocol = EConfigType.HYSTERIA.name.lowercase(),
                settings = OutboundBean.OutSettingsBean(),
                streamSettings = OutboundBean.StreamSettingsBean()
            )

            else -> null
        }
    }

    // ── Per-protocol builders — implementations are identical to each *Fmt.toOutbound ──

    private fun toOutboundVmess(profileItem: ProfileItem, port: Int): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.VMESS)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = port
            settings.id = profileItem.password.orEmpty()
            settings.security = profileItem.method
            settings.level = AppConfig.DEFAULT_LEVEL
        }

        val sni = outboundBean?.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean?.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    private fun toOutboundVless(profileItem: ProfileItem, port: Int): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.VLESS)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = port
            settings.id = profileItem.password.orEmpty()
            settings.encryption = profileItem.method
            settings.flow = profileItem.flow?.takeUnless { profileItem.network == NetworkType.XDRIVE.type }
            settings.level = AppConfig.DEFAULT_LEVEL
        }

        val sni = outboundBean?.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean?.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    private fun toOutboundShadowsocks(profileItem: ProfileItem, port: Int): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.SHADOWSOCKS)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = port
            settings.password = profileItem.password
            settings.method = profileItem.method
            settings.level = AppConfig.DEFAULT_LEVEL
        }

        val sni = outboundBean?.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean?.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    private fun toOutboundTrojan(profileItem: ProfileItem, port: Int): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.TROJAN)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = port
            settings.password = profileItem.password
            settings.flow = profileItem.flow
            settings.level = AppConfig.DEFAULT_LEVEL
        }

        val sni = outboundBean?.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean?.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    private fun toOutboundSocks(profileItem: ProfileItem, port: Int): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.SOCKS)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = port
            settings.level = AppConfig.DEFAULT_LEVEL
            if (!profileItem.username.isNullOrBlank()) {
                settings.user = profileItem.username.orEmpty()
                settings.pass = profileItem.password.orEmpty()
            }
        }

        return outboundBean
    }

    private fun toOutboundHttp(profileItem: ProfileItem, port: Int): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.HTTP)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = port
            settings.level = AppConfig.DEFAULT_LEVEL
            if (!profileItem.username.isNullOrBlank()) {
                settings.user = profileItem.username.orEmpty()
                settings.pass = profileItem.password.orEmpty()
            }
        }

        return outboundBean
    }

    private fun toOutboundWireguard(profileItem: ProfileItem, port: Int): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.WIREGUARD)

        val rawAddresses = profileItem.localAddress
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.ifEmpty { null }
            ?: listOf(AppConfig.WIREGUARD_LOCAL_ADDRESS_V4)

        val addresses = if (Prefs.bool(AppConfig.PREF_IPV6_ENABLED) == true) {
            rawAddresses
        } else {
            val ipv4Addresses = rawAddresses.filter { !it.contains(":") }
            ipv4Addresses.ifEmpty { listOf(AppConfig.WIREGUARD_LOCAL_ADDRESS_V4) }
        }

        outboundBean?.settings?.let { wireguard ->
            wireguard.secretKey = profileItem.secretKey
            wireguard.address = addresses
            wireguard.port = null
            wireguard.peers?.firstOrNull()?.let { peer ->
                peer.publicKey = profileItem.publicKey.orEmpty()
                peer.preSharedKey = profileItem.preSharedKey.nullIfBlank()
                peer.endpoint = Utils.getIpv6Address(profileItem.server) + ":$port"
            }
            wireguard.mtu = profileItem.mtu
            wireguard.reserved = profileItem.reserved
                ?.takeIf { it.isNotBlank() }
                ?.split(",")
                ?.filter { it.isNotBlank() }
                ?.map { it.trim().toIntOrNull() ?: return null }
            wireguard.remoteDNS = profileItem.remoteDNS
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { Utils.isPureIpAddress(it) }
                ?.takeIf { it.isNotEmpty() }
        }

        if (!profileItem.finalMask.isNullOrBlank()) {
            outboundBean?.streamSettings = OutboundBean.StreamSettingsBean()
            outboundBean?.streamSettings?.let {
                updateOutboundFinalMask(it, profileItem)
                it.network = null
            }
        }
        return outboundBean
    }

    private fun toOutboundHysteria2(profileItem: ProfileItem, port: Int): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.HYSTERIA2) ?: return null
        profileItem.network = NetworkType.HYSTERIA.type
        profileItem.alpn = "h3"

        outboundBean.settings?.let { server ->
            server.address = getServerAddress(profileItem)
            server.port = port
            server.version = 2
        }

        val sni = outboundBean.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    private fun toOutboundMasque(profileItem: ProfileItem, port: Int): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.MASQUE) ?: return null
        profileItem.network = NetworkType.MASQUE.type

        outboundBean.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = port
            settings.remoteDNS = profileItem.remoteDNS
                ?.split(",")
                ?.map(String::trim)
                ?.filter { Utils.isPureIpAddress(it) && !it.startsWith("[") }
                ?.takeIf { it.isNotEmpty() }
        }

        val sni = outboundBean.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }
        outboundBean.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }
        return outboundBean
    }

    private fun createTcpHttpRequest(
        host: String?,
        path: String?
    ): OutboundBean.StreamSettingsBean.TcpSettingsBean.HeaderBean.RequestBean {
        val requestString =
            """{"version":"1.1","method":"GET","headers":{"User-Agent":["Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.6478.122 Mobile Safari/537.36"],"Accept-Encoding":["gzip, deflate"],"Connection":["keep-alive"],"Pragma":"no-cache"}}"""
        val request = JsonUtil.fromJson(
            requestString,
            OutboundBean.StreamSettingsBean.TcpSettingsBean.HeaderBean.RequestBean::class.java
        ) ?: OutboundBean.StreamSettingsBean.TcpSettingsBean.HeaderBean.RequestBean()

        val parsedHost = host.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
        request.headers.Host = parsedHost.ifEmpty { null }
        request.path = path.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("/") }
        return request
    }

    /**
     * Configures transport settings for an outbound connection.
     *
     * Sets up protocol-specific transport options based on the profile settings.
     *
     * @param streamSettings The stream settings to configure
     * @param profileItem The profile containing transport configuration
     * @return The Server Name Indication (SNI) value to use, or null if not applicable
     */
    fun populateTransportSettings(streamSettings: OutboundBean.StreamSettingsBean, profileItem: ProfileItem): String? {
        val transport = profileItem.network.orEmpty()
        val headerType = profileItem.headerType
        val host = profileItem.host
        val path = profileItem.path
        val seed = profileItem.seed
//        val quicSecurity = profileItem.quicSecurity
//        val key = profileItem.quicKey
        val mode = profileItem.mode
        val serviceName = profileItem.serviceName
        val authority = profileItem.authority
        val xhttpMode = profileItem.xhttpMode
        val xhttpExtra = profileItem.xhttpExtra
        val finalMask = profileItem.finalMask
        var sni: String? = null
        streamSettings.network = transport.ifEmpty { NetworkType.TCP.type }
        when (streamSettings.network) {
            NetworkType.TCP.type -> {
                val tcpSetting = OutboundBean.StreamSettingsBean.TcpSettingsBean()
                if (headerType == AppConfig.HEADER_TYPE_HTTP) {
                    tcpSetting.header.type = AppConfig.HEADER_TYPE_HTTP
                    val requestObj = createTcpHttpRequest(host, path)
                    tcpSetting.header.request = requestObj
                    sni = requestObj.headers.Host?.getOrNull(0)
                } else {
                    tcpSetting.header.type = "none"
                    sni = host
                }
                streamSettings.tcpSettings = tcpSetting
            }

            NetworkType.KCP.type -> {
                val kcpSetting = OutboundBean.StreamSettingsBean.KcpSettingsBean()
                profileItem.kcpMtu?.let { kcpSetting.mtu = it }
                profileItem.kcpTti?.let { kcpSetting.tti = it }
                streamSettings.kcpSettings = kcpSetting
                val udpMaskList =
                    mutableListOf<OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean>()
                if (!headerType.isNullOrEmpty() && headerType != "none") {
                    val kcpHeaderType = when {
                        headerType == "wechat-video" -> "wechat"
                        else -> headerType
                    }
                    udpMaskList.add(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                            type = "mkcp-legacy",
                            settings =
                                OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                                    header = kcpHeaderType,
                                    value = if (headerType == "dns" && !host.isNullOrEmpty()) {
                                        host
                                    } else {
                                        null
                                    }
                                )
                        )
                    )
                }
                if (seed.isNullOrEmpty()) {
                    udpMaskList.add(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                            type = "mkcp-legacy"
                        )
                    )
                } else {
                    udpMaskList.add(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                            type = "mkcp-legacy",
                            settings = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                                value = seed
                            )
                        )
                    )
                }
                udpMaskList.reverse()
                streamSettings.finalmask = OutboundBean.StreamSettingsBean.FinalMaskBean(
                    udp = udpMaskList.toList()
                )
            }

            NetworkType.WS.type -> {
                val wssetting = OutboundBean.StreamSettingsBean.WsSettingsBean()
                wssetting.host = host.orEmpty()
                sni = host
                wssetting.path = path ?: "/"
                streamSettings.wsSettings = wssetting
            }

            NetworkType.HTTP_UPGRADE.type -> {
                val httpupgradeSetting = OutboundBean.StreamSettingsBean.HttpupgradeSettingsBean()
                httpupgradeSetting.host = host.orEmpty()
                sni = host
                httpupgradeSetting.path = path ?: "/"
                streamSettings.httpupgradeSettings = httpupgradeSetting
            }

            NetworkType.XHTTP.type -> {
                val xhttpSetting = OutboundBean.StreamSettingsBean.XhttpSettingsBean()
                xhttpSetting.host = host.orEmpty()
                sni = host
                xhttpSetting.path = path ?: "/"
                xhttpSetting.mode = xhttpMode
                xhttpSetting.extra = JsonUtil.parseString(xhttpExtra)
                streamSettings.xhttpSettings = xhttpSetting
            }

            NetworkType.MASQUE.type -> {
                val masqueSetting = OutboundBean.StreamSettingsBean.MasqueSettingsBean(
                    host = host.nullIfBlank(),
                    path = if (profileItem.masqueWarp) {
                        path.nullIfBlank()
                    } else {
                        normalizeMasquePath(path.nullIfBlank() ?: AppConfig.MASQUE_DEFAULT_PATH)
                    },
                    headers = buildMasqueHeaders(profileItem),
                    warp = buildMasqueWarpSettings(profileItem),
                )
                sni = if (profileItem.masqueWarp) AppConfig.MASQUE_WARP_SNI else host
                streamSettings.masqueSettings = masqueSetting
            }

            NetworkType.XDRIVE.type -> {
                val service = profileItem.service ?: AppConfig.XDRIVE_SERVICE_LOCAL
                val settings = profileItem.xdriveExtra.nullIfBlank()?.let { extra ->
                    val tuning = XdriveConfigValidator.parseExtra(extra) ?: return null
                    JsonUtil.fromJson(tuning.toString(), OutboundBean.StreamSettingsBean.XdriveSettingsBean::class.java)
                        ?: return null
                } ?: OutboundBean.StreamSettingsBean.XdriveSettingsBean()
                settings.service = service
                settings.endpoint = profileItem.endpoint.nullIfBlank()
                if (XdriveConfigValidator.usesSecrets(service)) {
                    settings.secrets = (XdriveConfigValidator.parseSecrets(profileItem.secrets) ?: return null)
                        .takeIf { it.isNotEmpty() }
                }
                when (service) {
                    AppConfig.XDRIVE_SERVICE_TEMPLATE -> settings.template = JsonUtil.parseString(profileItem.template)
                    AppConfig.XDRIVE_SERVICE_S3 -> settings.s3 = JsonUtil.parseString(profileItem.s3)
                    AppConfig.XDRIVE_SERVICE_DB -> settings.db = JsonUtil.parseString(profileItem.db)
                }
                streamSettings.xdriveSettings = settings
            }

            NetworkType.H2.type, NetworkType.HTTP.type -> {
                streamSettings.network = NetworkType.H2.type
                val h2Setting = OutboundBean.StreamSettingsBean.HttpSettingsBean()
                h2Setting.host = host.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
                sni = h2Setting.host.getOrNull(0)
                h2Setting.path = path ?: "/"
                streamSettings.httpSettings = h2Setting
            }

//                    "quic" -> {
//                        val quicsetting = QuicSettingBean()
//                        quicsetting.security = quicSecurity ?: "none"
//                        quicsetting.key = key.orEmpty()
//                        quicsetting.header.type = headerType ?: "none"
//                        quicSettings = quicsetting
//                    }

            NetworkType.GRPC.type -> {
                val grpcSetting = OutboundBean.StreamSettingsBean.GrpcSettingsBean()
                grpcSetting.multiMode = mode == "multi"
                grpcSetting.serviceName = serviceName.orEmpty()
                grpcSetting.authority = authority.orEmpty()
                grpcSetting.idle_timeout = 60
                grpcSetting.health_check_timeout = 20
                sni = authority
                streamSettings.grpcSettings = grpcSetting
            }

            NetworkType.HYSTERIA.type -> {
                val hysteriaSetting = OutboundBean.StreamSettingsBean.HysteriaSettingsBean(
                    version = 2,
                    auth = profileItem.password.orEmpty(),
                )
                val quicParams = OutboundBean.StreamSettingsBean.FinalMaskBean.QuicParamsBean(
                    brutalUp = profileItem.bandwidthUp.nullIfBlank(),
                    brutalDown = profileItem.bandwidthDown.nullIfBlank(),
                )
                quicParams.congestion = if (quicParams.brutalUp != null || quicParams.brutalDown != null) "brutal" else null
                val udpMasks = mutableListOf<OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean>()
                if (!profileItem.portHopping.isNullOrBlank()) {
                    val rawInterval = profileItem.portHoppingInterval?.trim().nullIfBlank()
                        ?: Prefs.string(AppConfig.PREF_HYSTERIA2_HOP_INTERVAL)?.trim().nullIfBlank()
                    val defaultInterval = AppConfig.HYSTERIA2_HOP_INTERVAL_DEFAULT
                    val interval = if (rawInterval == null) {
                        defaultInterval
                    } else {
                        val singleValue = rawInterval.toIntOrNull()
                        if (singleValue != null) {
                            if (singleValue < 5) {
                                defaultInterval
                            } else {
                                rawInterval
                            }
                        } else {
                            val parts = rawInterval.split('-')
                            if (parts.size == 2) {
                                val start = parts[0].trim().toIntOrNull()
                                val end = parts[1].trim().toIntOrNull()
                                if (start != null && end != null) {
                                    val minStart = maxOf(5, start)
                                    val minEnd = maxOf(minStart, end)
                                    "$minStart-$minEnd"
                                } else {
                                    defaultInterval
                                }
                            } else {
                                defaultInterval
                            }
                        }
                    }
                    // UDP Hop handles dialing, so Xray requires it to be the first UDP mask.
                    udpMasks.add(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                            type = "udphop",
                            settings = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                                mode = "intervalLocal,intervalRemote",
                                remotePorts = profileItem.portHopping,
                                interval = interval
                            )
                        )
                    )
                }
                val obfs = profileItem.obfs?.trim()?.lowercase()
                if ((obfs == AppConfig.HYSTERIA2_OBFS_SALAMANDER || obfs == AppConfig.HYSTERIA2_OBFS_GECKO) &&
                    !profileItem.obfsPassword.isNullOrBlank()
                ) {
                    // Xray implements Gecko as Salamander with a packet padding range.
                    val packetSize = if (obfs == AppConfig.HYSTERIA2_OBFS_GECKO) {
                        val min = profileItem.minPacketSize ?: AppConfig.HYSTERIA2_GECKO_MIN_PACKET_SIZE
                        val max = profileItem.maxPacketSize ?: AppConfig.HYSTERIA2_GECKO_MAX_PACKET_SIZE
                        "$min-$max"
                    } else {
                        null
                    }
                    udpMasks.add(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                            type = AppConfig.HYSTERIA2_OBFS_SALAMANDER,
                            settings = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                                password = profileItem.obfsPassword.orEmpty(),
                                packetSize = packetSize
                            )
                        )
                    )
                }
                streamSettings.hysteriaSettings = hysteriaSetting
                streamSettings.finalmask = OutboundBean.StreamSettingsBean.FinalMaskBean(
                    udp = udpMasks.takeIf { it.isNotEmpty() }?.toList(),
                    quicParams = quicParams
                )
            }
        }
        finalMask?.let {
            val parsedFinalMask = JsonUtil.parseString(finalMask)
            if (parsedFinalMask != null) {
                streamSettings.finalmask = parsedFinalMask
            } else {
                LogUtil.w("V2rayConfigManager", "Invalid finalMask JSON, keeping previously generated finalmask")
            }
        }
        return sni
    }

    /**
     * Configures TLS or REALITY security settings for an outbound connection.
     *
     * Sets up security-related parameters like certificates, fingerprints, and SNI.
     *
     * @param streamSettings The stream settings to configure
     * @param profileItem The profile containing security configuration
     * @param sniExt An external SNI value to use if the profile doesn't specify one
     */
    fun populateTlsSettings(streamSettings: OutboundBean.StreamSettingsBean, profileItem: ProfileItem, sniExt: String?) {
        val streamSecurity = profileItem.security.orEmpty()
        val allowInsecure = profileItem.network != NetworkType.MASQUE.type &&
            profileItem.insecure == true && profileItem.pinnedCA256.isNullOrEmpty()
        val sni = if (profileItem.sni.isNullOrEmpty()) {
            when {
                profileItem.network == NetworkType.XDRIVE.type -> null
                !sniExt.isNullOrBlank() && Utils.isDomainName(sniExt) -> sniExt
                !profileItem.server.isNullOrBlank() && Utils.isDomainName(profileItem.server) -> profileItem.server
                else -> sniExt
            }
        } else {
            profileItem.sni
        }

        val effectiveSecurity = if (profileItem.network == NetworkType.MASQUE.type) {
            AppConfig.TLS
        } else {
            streamSecurity
        }
        streamSettings.security = effectiveSecurity.nullIfBlank()
        if (streamSettings.security == null) return
        val tlsSetting = OutboundBean.StreamSettingsBean.TlsSettingsBean(
            allowInsecure = allowInsecure,
            serverName = sni.nullIfBlank(),
            fingerprint = profileItem.fingerPrint.nullIfBlank(),
            alpn = profileItem.alpn?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.takeIf { !it.isNullOrEmpty() },
            echConfigList = profileItem.echConfigList.nullIfBlank(),
            verifyPeerCertByName = profileItem.verifyPeerCertByName.nullIfBlank(),
            pinnedPeerCertSha256 = profileItem.pinnedCA256.nullIfBlank(),
            publicKey = profileItem.publicKey.nullIfBlank(),
            shortId = profileItem.shortId.nullIfBlank(),
            spiderX = profileItem.spiderX.nullIfBlank(),
            mldsa65Verify = profileItem.mldsa65Verify.nullIfBlank(),
        )
        if (streamSettings.security == AppConfig.TLS) {
            RootCertificateManager.configureCoreTls(tlsSetting)
            streamSettings.tlsSettings = tlsSetting
            streamSettings.realitySettings = null
        } else if (streamSettings.security == AppConfig.REALITY) {
            streamSettings.tlsSettings = null
            streamSettings.realitySettings = tlsSetting
        }

        if (profileItem.finalMask.isNullOrEmpty()) {
            updateOutboundFragment(streamSettings)
        }
    }

    /**
     * Updates the outbound with fragment settings for traffic optimization.
     *
     * Configures packet fragmentation for TLS and REALITY protocols if enabled.
     *
     * @param streamSettings The streamSettings object to be modified
     * @return true if fragment configuration was successful, false otherwise
     */
    private fun updateOutboundFragment(streamSettings: OutboundBean.StreamSettingsBean): Boolean {
        try {
            if (Prefs.bool(AppConfig.PREF_FRAGMENT_ENABLED, false) == false) {
                return true
            }
            if (streamSettings.security != AppConfig.TLS
                && streamSettings.security != AppConfig.REALITY
            ) {
                return true
            }
            if (!streamSettings.sockopt?.dialerProxy.isNullOrBlank()) {
                return true
            }

            var packets =
                Prefs.string(AppConfig.PREF_FRAGMENT_PACKETS) ?: "tlshello"
            if (streamSettings.security == AppConfig.REALITY
                && packets == "tlshello"
            ) {
                packets = "1-3"
            }

            val fragmentMask = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                type = "fragment",
                settings = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                    packets = packets,
                    length = Prefs.string(AppConfig.PREF_FRAGMENT_LENGTH)
                        ?: "50-100",
                    delay = Prefs.string(AppConfig.PREF_FRAGMENT_INTERVAL)
                        ?: "10-20",
                    maxSplit = Prefs.string(AppConfig.PREF_FRAGMENT_MAXSPLIT)
                        ?: "10"
                )
            )
            val noiseMask = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                type = "noise",
                settings = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                    noise = listOf(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean.NoiseMaskBean(
                            rand = "10-20",
                            delay = "10-16",
                        )
                    )
                )
            )

            val finalMaskObj = streamSettings.finalmask?.let { existingFinalMask ->
                JsonUtil.parseString(JsonUtil.toJson(existingFinalMask))
            } ?: JsonObject()

            fun appendMask(scope: String, mask: OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean) {
                val current = finalMaskObj.get(scope)
                if (current != null && current.isJsonArray && current.asJsonArray.size() > 0) {
                    return
                }

                val newArray = JsonArray()
                newArray.add(JsonUtil.parseString(JsonUtil.toJson(mask)))

                if (current != null && current.isJsonArray) {
                    current.asJsonArray.forEach { newArray.add(it) }
                }
                finalMaskObj.add(scope, newArray)
            }

            appendMask("tcp", fragmentMask)
            appendMask("udp", noiseMask)
            streamSettings.finalmask = finalMaskObj
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to update outbound fragment", e)
            return false
        }
        return true
    }

    /** Builds MASQUE request headers, including optional HTTP Basic authentication. */
    private fun buildMasqueHeaders(profileItem: ProfileItem): Map<String, String>? {
        val headers = parseMasqueHeaders(profileItem.masqueHeaders)
        if (profileItem.masqueWarp) return headers.takeIf { it.isNotEmpty() }

        val user = profileItem.username?.takeIf { it.isNotBlank() }
        val password = profileItem.password?.takeIf { it.isNotBlank() }
        if (user != null || password != null) {
            val credentials = "${user.orEmpty()}:${password.orEmpty()}".toByteArray(Charsets.UTF_8)
            headers["Authorization"] = "Basic ${Base64.encodeToString(credentials, Base64.NO_WRAP)}"
        }
        return headers.takeIf { it.isNotEmpty() }
    }

    private fun buildMasqueWarpSettings(
        profileItem: ProfileItem
    ): OutboundBean.StreamSettingsBean.MasqueWarpSettingsBean? {
        if (!profileItem.masqueWarp) return null
        return OutboundBean.StreamSettingsBean.MasqueWarpSettingsBean(
            privateKey = profileItem.masqueWarpPrivateKey,
            publicKey = profileItem.masqueWarpPublicKey,
            address = profileItem.masqueWarpAddress
                ?.split(",")
                ?.map(String::trim)
                ?.filter(String::isNotEmpty)
                ?.takeIf { it.isNotEmpty() },
        )
    }

    private fun parseMasqueHeaders(value: String?): MutableMap<String, String> {
        val raw = value?.trim().orEmpty()
        if (raw.startsWith("{")) {
            return JsonUtil.parseHeadersToMap(raw).toMutableMap()
        }
        return raw.lineSequence()
            .mapNotNull { line ->
                val separator = line.indexOf(':')
                if (separator <= 0) return@mapNotNull null
                val name = line.substring(0, separator).trim()
                val headerValue = line.substring(separator + 1).trim()
                name.takeIf { it.isNotEmpty() }?.let { it to headerValue }
            }
            .toMap()
            .toMutableMap()
    }

    private fun normalizeMasquePath(path: String): String = path
        .replace("{?target,ipproto}", "?target=*&ipproto=*")
        .replace("{?ipproto,target}", "?ipproto=*&target=*")
        .replace("{&target,ipproto}", "&target=*&ipproto=*")
        .replace("{&ipproto,target}", "&ipproto=*&target=*")
        .replace("{target}", "*")
        .replace("{ipproto}", "*")

    private fun getServerAddress(profileItem: ProfileItem): String {
        if (Utils.isPureIpAddress(profileItem.server.orEmpty())) {
            return profileItem.server.orEmpty()
        }

        val domain = HttpUtil.toIdnDomain(profileItem.server.orEmpty())
        if (Prefs.string(
                AppConfig.PREF_OUTBOUND_DOMAIN_RESOLVE_METHOD,
                AppConfig.OUTBOUND_DOMAIN_RESOLVE_DEFAULT
            ) != "2"
        ) {
            return domain
        }
        //Resolve and replace domain
        val resolvedIps = HttpUtil.resolveHostToIP(domain, Prefs.bool(AppConfig.PREF_PREFER_IPV6, false))
        if (resolvedIps.isNullOrEmpty()) {
            return domain
        }
        return resolvedIps.first()
    }

    fun updateOutboundFinalMask(streamSettings: OutboundBean.StreamSettingsBean, profileItem: ProfileItem) {
        val finalMask = profileItem.finalMask
        finalMask?.let {
            val parsedFinalMask = JsonUtil.parseString(profileItem.finalMask)
            if (parsedFinalMask != null) {
                streamSettings.finalmask = parsedFinalMask
            } else {
                LogUtil.w("V2rayConfigManager", "Invalid finalMask JSON, keeping previously generated finalmask")
            }
        }
    }
}
