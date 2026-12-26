package com.v2ray.ang.dto.share

@Suppress("PropertyName")
data class V2rayNShareItem(
    val IndexId: String?,
    val ConfigType: Int?,
    val ConfigVersion: Int?,
    val Subid: String?,
    val IsSub: Boolean?,
    val PreSocksPort: Int?,
    val Remarks: String?,
    val Address: String?,
    val Port: Int?,
    val Password: String?,
    val Username: String?,
    val Network: String?,
    val StreamSecurity: String?,
    val AllowInsecure: String?,
    val Sni: String?,
    val Alpn: String?,
    val Fingerprint: String?,
    val PublicKey: String?,
    val ShortId: String?,
    val SpiderX: String?,
    val Mldsa65Verify: String?,

    val CertSha: String?,
    val EchConfigList: String?,
    val VerifyPeerCertByName: String?,
    val Finalmask: String?,
    val ProtoExtraObj: V2rayNProtocolExtraShareItem?,
    val TransportExtraObj: V2rayNTransportExtraShareItem?,
    val MuxExtraObj: V2rayNMuxExtraShareItem?
) {
    /** v2rayN stores Multiplex somewhere else than the protocol/transport extras. */
    data class V2rayNMuxExtraShareItem(
        val Xray: Mux4Ray?
    ) {
        data class Mux4Ray(
            val Enabled: Boolean?,
            val MaxInnerConns: Int?,
            val XudpMaxInnerConns: Int?,
            val XudpProxyUDP443: String?,
            val MaxReuseTimes: Int?,
            val XudpMaxReuseTimes: Int?
        )
    }
    data class V2rayNProtocolExtraShareItem(
        val AlterId: Int?,
        val VmessSecurity: String?,
        val Flow: String?,
        val VlessEncryption: String?,
        val SsMethod: String?,
        val WgPublicKey: String?,
        val WgPresharedKey: String?,
        val WgInterfaceAddress: String?,
        val WgReserved: String?,
        val WgMtu: Int?,
        val WgDns: String?,
        val SalamanderPass: String?,
        val UpMbps: Int?,
        val DownMbps: Int?,
        val Ports: String?,
        val HopInterval: String?,
        val GroupType: String?,
        val ChildItems: String?,
        val SubChildItems: String?,
        val Filter: String?,
        val MultipleLoad: Int?,
        val MasquePath: String?,
        val MasqueHeaders: String?
    )

    data class V2rayNTransportExtraShareItem(
        val RawHeaderType: String?,
        val Host: String?,
        val Path: String?,
        val XhttpMode: String?,
        val XhttpExtra: String?,
        val GrpcAuthority: String?,
        val GrpcServiceName: String?,
        val GrpcMode: String?,
        val KcpHeaderType: String?,
        val KcpSeed: String?,
        val KcpMtu: Int?
    )
}
