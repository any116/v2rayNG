package com.v2ray.ang.fmt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.extension.network.hostWithoutBrackets
import com.v2ray.ang.extension.text.nullIfBlank
import com.v2ray.ang.util.Utils
import java.net.URI

object Hysteria2Fmt : FmtBase() {
    /**
     * Parses a Hysteria2 URI string into a ProfileItem object.
     *
     * @param str the Hysteria2 URI string to parse
     * @return the parsed ProfileItem object, or null if parsing fails
     */
    fun parse(str: String): ProfileItem {
        val config = ProfileItem.create(EConfigType.HYSTERIA2)

        val uri = URI(Utils.fixIllegalUrl(str))
        config.remarks = Utils.decodeURIComponent(uri.fragment.orEmpty()).ifEmpty { "none" }
        config.server = uri.hostWithoutBrackets
        config.serverPort = uri.port.toString()
        config.password = uri.userInfo
        config.security = AppConfig.TLS

        if (!uri.rawQuery.isNullOrEmpty()) {
            val queryParam = getQueryParam(uri)

            getItemFormQuery(config, queryParam)

            config.security = queryParam["security"] ?: AppConfig.TLS
            config.obfs = queryParam["obfs"]?.trim()?.lowercase().nullIfBlank()
                ?.takeUnless { it == AppConfig.HYSTERIA2_OBFS_NONE }
            config.obfsPassword = queryParam["obfs-password"]
            config.minPacketSize = queryParam["minPacketSize"]?.toIntOrNull()
            config.maxPacketSize = queryParam["maxPacketSize"]?.toIntOrNull()
            if (config.obfs == AppConfig.HYSTERIA2_OBFS_GECKO) {
                config.minPacketSize = config.minPacketSize ?: AppConfig.HYSTERIA2_GECKO_MIN_PACKET_SIZE
                config.maxPacketSize = config.maxPacketSize ?: AppConfig.HYSTERIA2_GECKO_MAX_PACKET_SIZE
            }
            config.portHopping = queryParam["mport"]
            config.pinnedCA256 = queryParam["pinSHA256"]
        }

        // The generic query parser defaults to TCP, but Hysteria2 always uses its QUIC transport.
        config.network = NetworkType.HYSTERIA.type
        return config
    }

    /**
     * Converts a ProfileItem object to a URI string.
     *
     * @param config the ProfileItem object to convert
     * @return the converted URI string
     */
    fun toUri(config: ProfileItem): String {
        val dicQuery = HashMap<String, String>()

        config.security?.let { dicQuery["security"] = it }
        config.sni.nullIfBlank()?.let { dicQuery["sni"] = it }
        config.alpn.nullIfBlank()?.let { dicQuery["alpn"] = it }
        dicQuery["insecure"] = if (config.insecure == true) "1" else "0"

        val obfs = config.obfs?.trim()?.lowercase().nullIfBlank()
            ?.takeUnless { it == AppConfig.HYSTERIA2_OBFS_NONE }
        if (obfs != null) {
            dicQuery["obfs"] = obfs
            config.obfsPassword?.takeIf { it.isNotEmpty() }?.let { dicQuery["obfs-password"] = it }
            if (obfs == AppConfig.HYSTERIA2_OBFS_GECKO) {
                config.minPacketSize?.let { dicQuery["minPacketSize"] = it.toString() }
                config.maxPacketSize?.let { dicQuery["maxPacketSize"] = it.toString() }
            }
        }
        config.portHopping.nullIfBlank()?.let { dicQuery["mport"] = it }
        config.pinnedCA256.nullIfBlank()?.let { dicQuery["pinSHA256"] = it }

        return toUri(config, config.password, dicQuery)
    }
}