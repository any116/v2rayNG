package com.v2ray.ang.fmt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.dto.share.VmessQRCode
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.extension.network.hostWithoutBrackets
import com.v2ray.ang.extension.text.nullIfBlank
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import okio.ByteString.Companion.encodeUtf8
import java.net.URI

object VmessFmt : FmtBase() {
    /**
     * Parses a Vmess string into a ProfileItem object.
     *
     * @param str the Vmess string to parse
     * @return the parsed ProfileItem object, or null if parsing fails
     */
    fun parse(str: String): ProfileItem? {
        if (str.substringBefore('?').substringBefore('#').contains('@')) {
            return parseVmessStd(str)
        }

        val config = ProfileItem.create(EConfigType.VMESS)

        val result = Utils.decode(str.replace(EConfigType.VMESS.protocolScheme, ""))
        if (result.isEmpty()) {
            LogUtil.w(AppConfig.TAG, "Toast decoding failed")
            return null
        }
        val vmessQRCode = JsonUtil.fromJson(result, VmessQRCode::class.java) ?: return null
        // Although VmessQRCode fields are non null, looks like Gson may still create null fields
        if (vmessQRCode.add.isNullOrEmpty()
            || vmessQRCode.port.isNullOrEmpty()
            || vmessQRCode.id.isNullOrEmpty()
            || vmessQRCode.net.isNullOrEmpty()
        ) {
            LogUtil.w(AppConfig.TAG, "Toast incorrect protocol")
            return null
        }

        config.remarks = vmessQRCode.ps
        config.server = vmessQRCode.add
        config.serverPort = vmessQRCode.port
        config.password = vmessQRCode.id
        config.method = vmessQRCode.scy.takeUnless { it.isNullOrEmpty() } ?: AppConfig.DEFAULT_SECURITY

        config.network = vmessQRCode.net
        config.headerType = vmessQRCode.type
        config.host = vmessQRCode.host
        config.path = vmessQRCode.path

        when (NetworkType.fromString(config.network)) {
            NetworkType.KCP -> {
                config.seed = vmessQRCode.path
            }

            NetworkType.GRPC -> {
                config.mode = vmessQRCode.type
                config.serviceName = vmessQRCode.path
                config.authority = vmessQRCode.host
            }

            else -> {}
        }

        config.security = vmessQRCode.tls
        config.sni = vmessQRCode.sni
        config.fingerPrint = vmessQRCode.fp
        config.alpn = vmessQRCode.alpn
        config.insecure = vmessQRCode.insecure == "1"
        config.verifyPeerCertByName = vmessQRCode.vcn
        config.pinnedCA256 = vmessQRCode.pcs

        return config
    }

    /**
     * Converts a ProfileItem object to a URI string.
     *
     * @param config the ProfileItem object to convert
     * @return the converted URI string
     */
    fun toUri(config: ProfileItem): String {
        val network = NetworkType.fromString(config.network)
        val isGrpc = network == NetworkType.GRPC
        val vmessQRCode = VmessQRCode(
            v = "2",
            ps = config.remarks,
            add = config.server.orEmpty(),
            port = config.serverPort.orEmpty(),
            id = config.password.orEmpty(),
            scy = config.method.orEmpty(),
            net = config.network.orEmpty(),
            type = if (isGrpc) config.mode.orEmpty() else config.headerType.orEmpty(),
            host = when (network) {
                NetworkType.GRPC -> config.authority.nullIfBlank() ?: config.host.orEmpty()
                else -> config.host.orEmpty()
            },
            path = when (network) {
                NetworkType.KCP -> config.seed.nullIfBlank() ?: config.path.orEmpty()
                NetworkType.GRPC -> config.serviceName.nullIfBlank() ?: config.path.orEmpty()
                else -> config.path.orEmpty()
            },
            tls = config.security.orEmpty(),
            sni = config.sni.orEmpty(),
            fp = config.fingerPrint.orEmpty(),
            alpn = config.alpn.orEmpty(),
            insecure = when (config.insecure) {
                true -> "1"
                false -> "0"
                null -> ""
            },
            vcn = config.verifyPeerCertByName.orEmpty(),
            pcs = config.pinnedCA256.orEmpty()
        )
        val json = JsonUtil.toJson(vmessQRCode)
        return json.encodeUtf8().base64()
    }

    /**
     * Parses a standard Vmess URI string into a ProfileItem object.
     *
     * @param str the standard Vmess URI string to parse
     * @return the parsed ProfileItem object, or null if parsing fails
     */
    fun parseVmessStd(str: String): ProfileItem? {
        val config = ProfileItem.create(EConfigType.VMESS)

        val uri = URI(Utils.fixIllegalUrl(str))
        if (uri.rawQuery.isNullOrEmpty()) return null
        if (!isValidEndpoint(uri)) return null
        val queryParam = getQueryParam(uri)

        config.remarks = getRemark(uri)
        config.server = uri.hostWithoutBrackets
        config.serverPort = uri.port.toString()
        config.password = uri.userInfo
        config.method = AppConfig.DEFAULT_SECURITY

        getItemFromQuery(config, queryParam)

        return config
    }
}
