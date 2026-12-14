package com.v2ray.ang.fmt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.extension.network.hostWithoutBrackets
import com.v2ray.ang.extension.text.nullIfBlank
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.Utils
import java.net.URI

/** Hysteria 2 URI codec following the official URI scheme, with Xray TLS extensions on import. */
object Hysteria2Fmt : FmtBase() {
    fun parse(str: String): ProfileItem {
        val raw = Utils.fixIllegalUrl(str)
        val uri = parseUri(raw)
        val authority = raw.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        val rawAuthority = authority.substringAfterLast('@')
        val hostAndPorts = splitHostAndPorts(rawAuthority)
        val ports = hostAndPorts.second
        require(uri.hostWithoutBrackets.isNotBlank()) { "Missing Hysteria 2 server address" }
        require(ports == null || validatePorts(ports)) { "Invalid Hysteria 2 port list" }
        val port = ports?.substringBefore(',')?.substringBefore('-')?.toIntOrNull()
            ?: uri.port.takeIf { it in 1..65535 }
            ?: AppConfig.DEFAULT_PORT
        val config = ProfileItem.create(EConfigType.HYSTERIA2).apply {
            remarks = getRemark(uri)
            server = uri.hostWithoutBrackets
            serverPort = port.toString()
            portHopping = ports
            password = uri.rawUserInfo?.let(Utils::decodeURIComponent)
            security = AppConfig.TLS
            network = NetworkType.HYSTERIA.type
        }
        val query = getQueryParam(uri)
        config.sni = query["sni"]
        config.insecure = query["insecure"]?.let { it == "1" || it.equals("true", true) } ?: false
        config.pinnedCA256 = query["pinSHA256"] ?: query["pcs"]
        config.echConfigList = query["ech"]
        config.obfs = query["obfs"]?.trim()?.lowercase()?.nullIfBlank()
            ?.takeUnless { it == AppConfig.HYSTERIA2_OBFS_NONE }
        config.obfsPassword = query["obfs-password"]
        if (config.obfs == AppConfig.HYSTERIA2_OBFS_GECKO) {
            config.minPacketSize = query["minPacketSize"]?.toIntOrNull()
                ?: AppConfig.HYSTERIA2_GECKO_MIN_PACKET_SIZE
            config.maxPacketSize = query["maxPacketSize"]?.toIntOrNull()
                ?: AppConfig.HYSTERIA2_GECKO_MAX_PACKET_SIZE
        }
        // Accept legacy/application Xray extensions without emitting them as standard URI parameters.
        config.portHoppingInterval = query["hop-interval"] ?: query["hopInterval"]
        config.fingerPrint = query["fp"]
        config.verifyPeerCertByName = query["vcn"]
        query["mport"]?.let { config.portHopping = it }
        query["ports"]?.let { config.portHopping = it }
        return config
    }

    /** Returns the URI payload without scheme, as required by the profile share dispatcher. */
    fun toUri(config: ProfileItem): String {
        val query = linkedMapOf<String, String>()
        config.obfs?.trim()?.lowercase()?.nullIfBlank()
            ?.takeUnless { it == AppConfig.HYSTERIA2_OBFS_NONE }?.let { obfs ->
                query["obfs"] = obfs
                config.obfsPassword?.takeIf { it.isNotEmpty() }?.let { query["obfs-password"] = it }
            }
        config.sni.nullIfBlank()?.let { query["sni"] = it }
        if (config.insecure == true) query["insecure"] = "1"
        config.pinnedCA256.nullIfBlank()?.let { query["pinSHA256"] = it }
        config.echConfigList.nullIfBlank()?.let { query["ech"] = it }
        // Xray-specific TLS and FinalMask extensions; not part of the Hysteria standard URI set.
        config.fingerPrint.nullIfBlank()?.let { query["fp"] = it }
        config.verifyPeerCertByName.nullIfBlank()?.let { query["vcn"] = it }
        config.portHoppingInterval.nullIfBlank()?.let { query["hop-interval"] = it }
        val ports = config.portHopping?.nullIfBlank()?.also { require(validatePorts(it)) }
        val host = Utils.getIpv6Address(HttpUtil.toIdnDomain(config.server.orEmpty()))
        val port = ports ?: config.serverPort.orEmpty()
        val userInfo = config.password?.takeIf { it.isNotEmpty() }?.let { Utils.encodeURIComponent(it) }
        val auth = userInfo?.let { "$it@" }.orEmpty()
        val encodedQuery = query.entries.joinToString("&") { (key, value) ->
            "${Utils.encodeURIComponent(key)}=${Utils.encodeURIComponent(value)}"
        }
        val fragment = config.remarks.takeIf { it.isNotEmpty() }?.let { "#${Utils.encodeURIComponent(it)}" }.orEmpty()
        return "$auth$host:$port/" + (if (encodedQuery.isEmpty()) "" else "?$encodedQuery") + fragment
    }

    private fun parseUri(raw: String): URI {
        val schemeEnd = raw.indexOf("://")
        require(schemeEnd > 0)
        val prefix = raw.substring(0, schemeEnd + 3)
        val rest = raw.substring(schemeEnd + 3)
        val authorityEnd = listOf(rest.indexOf('/'), rest.indexOf('?'), rest.indexOf('#'))
            .filter { it >= 0 }.minOrNull() ?: rest.length
        val authority = rest.substring(0, authorityEnd)
        val authEnd = authority.lastIndexOf('@')
        val hostPorts = authority.substring(authEnd + 1)
        val (host, ports) = splitHostAndPorts(hostPorts)
        val port = ports?.substringBefore(',')?.substringBefore('-')
        val normalizedAuthority = (if (authEnd >= 0) authority.substring(0, authEnd + 1) else "") +
            host + (port?.let { ":$it" } ?: "")
        return URI(prefix + normalizedAuthority + rest.substring(authorityEnd))
    }

    private fun splitHostAndPorts(value: String): Pair<String, String?> {
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            require(end > 0)
            val suffix = value.substring(end + 1)
            return value.substring(0, end + 1) to suffix.removePrefix(":").takeIf { it.isNotEmpty() }
        }
        val colon = value.lastIndexOf(':')
        if (colon < 0) return value to null
        val possiblePorts = value.substring(colon + 1)
        return if (possiblePorts.firstOrNull()?.isDigit() == true) {
            value.substring(0, colon) to possiblePorts
        } else value to null
    }

    private fun validatePorts(value: String): Boolean {
        if (value.isBlank()) return false
        return value.split(',').all { part ->
            val bounds = part.split('-')
            if (bounds.size !in 1..2) return@all false
            val ports = bounds.map { it.toIntOrNull() ?: return@all false }
            ports.all { it in 1..65535 } && (ports.size == 1 || ports[0] <= ports[1])
        }
    }
}
