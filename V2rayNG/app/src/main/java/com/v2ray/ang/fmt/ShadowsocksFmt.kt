package com.v2ray.ang.fmt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.extension.text.nullIfBlank
import com.v2ray.ang.extension.network.hostWithoutBrackets
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import okio.ByteString.Companion.encodeUtf8
import java.net.URI

object ShadowsocksFmt : FmtBase() {
    /**
     * Parses a Shadowsocks URI string into a ProfileItem object.
     *
     * @param str the Shadowsocks URI string to parse
     * @return the parsed ProfileItem object, or null if parsing fails
     */
    fun parse(str: String): ProfileItem? {
        return parseSip002(str) ?: parseLegacy(str)
    }

    /**
     * Parses a SIP002 Shadowsocks URI string into a ProfileItem object.
     *
     * @param str the SIP002 Shadowsocks URI string to parse
     * @return the parsed ProfileItem object, or null if parsing fails
     */
    fun parseSip002(str: String): ProfileItem? {
        val config = ProfileItem.create(EConfigType.SHADOWSOCKS)

        val uri = URI(Utils.fixIllegalUrl(str))
        if (uri.hostWithoutBrackets.isEmpty()) return null
        if (uri.port !in 1..65535) return null
        val userInfo = uri.userInfo
        if (userInfo.isNullOrEmpty()) return null

        config.remarks = getRemark(uri)
        config.server = uri.hostWithoutBrackets
        config.serverPort = uri.port.toString()

        val credentials = if (userInfo.contains(":")) userInfo else Utils.decode(userInfo)
        val parts = credentials.split(":", limit = 2)
        if (parts.size != 2 || parts.first().isBlank()) return null
        config.method = parts.first()
        config.password = parts.last()

        if (!uri.rawQuery.isNullOrEmpty()) {
            val plugin = getQueryParam(uri)["plugin"]
            if (plugin?.contains("obfs=http") == true) {
                val queryPairs = HashMap<String, String>()
                for (pair in plugin.split(";")) {
                    val parts = pair.split("=", limit = 2)
                    if (parts.size == 2) {
                        queryPairs[parts.first()] = parts.last()
                    }
                }
                config.network = NetworkType.TCP.type
                config.headerType = AppConfig.HEADER_TYPE_HTTP
                config.host = queryPairs["obfs-host"]
                config.path = queryPairs["path"]
            }
        }

        return config
    }

    /**
     * Parses a legacy Shadowsocks URI string into a ProfileItem object.
     *
     * @param str the legacy Shadowsocks URI string to parse
     * @return the parsed ProfileItem object, or null if parsing fails
     */
    fun parseLegacy(str: String): ProfileItem? {
        val config = ProfileItem.create(EConfigType.SHADOWSOCKS)
        var result = str.replace(EConfigType.SHADOWSOCKS.protocolScheme, "")
        val indexSplit = result.indexOf("#")
        if (indexSplit > 0) {
            try {
                config.remarks =
                    Utils.decodeURIComponent(result.substring(indexSplit + 1, result.length))
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to decode remarks in SS legacy URL", e)
            }

            result = result.substring(0, indexSplit)
        }

        //part decode
        val indexS = result.indexOf("@")
        result = if (indexS > 0) {
            Utils.decode(result.substring(0, indexS)) + result.substring(indexS)
        } else {
            Utils.decode(result)
        }

        val legacyPattern = "^(.+?):(.*)@(.+?):(\\d+?)/?$".toRegex()
        val match = legacyPattern.matchEntire(result) ?: return null

        config.server = match.groupValues[3].removeSurrounding("[", "]")
        config.serverPort = match.groupValues[4]
        config.password = match.groupValues[2]
        config.method = match.groupValues[1].lowercase()

        return config
    }

    /**
     * Converts a ProfileItem object to a URI string.
     *
     * @param config the ProfileItem object to convert
     * @return the converted URI string
     */
    fun toUri(config: ProfileItem): String {
        val pw = "${config.method}:${config.password}"
        val query = if (config.headerType == AppConfig.HEADER_TYPE_HTTP) {
            linkedMapOf("plugin" to buildString {
                append("obfs-local;obfs=http")
                config.host.nullIfBlank()?.let { append(";obfs-host=").append(it) }
                config.path.nullIfBlank()?.let { append(";path=").append(it) }
            })
        } else null
        return toUri(config, pw.encodeUtf8().base64(includePadding = false), query)
    }
}
