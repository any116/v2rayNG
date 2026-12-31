package com.v2ray.ang.fmt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.extension.network.hostWithoutBrackets
import com.v2ray.ang.extension.text.nullIfBlank
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.Utils
import com.v2ray.ang.util.XdriveConfigValidator
import java.net.URI

open class FmtBase {
    /**
     * Converts a ProfileItem object to a URI string.
     *
     * @param config the ProfileItem object to convert
     * @param userInfo the user information to include in the URI
     * @param dicQuery the query parameters to include in the URI
     * @return the converted URI string
     */
    fun toUri(config: ProfileItem, userInfo: String?, dicQuery: HashMap<String, String>?): String {
        val query = dicQuery?.entries?.joinToString(separator = "&", prefix = "?") { (key, value) ->
            "$key=${Utils.encodeURIComponent(value)}"
        }.orEmpty()

        val encodedUserInfo = userInfo?.takeIf { it.isNotEmpty() }?.let(Utils::encodeURIComponent)
        val url = String.format(
            "%s%s:%s",
            encodedUserInfo?.let { "$it@" }.orEmpty(),
            Utils.getIpv6Address(HttpUtil.toIdnDomain(config.server.orEmpty())),
            config.serverPort
        )

        return "$url$query#${Utils.encodeURIComponent(config.remarks)}"
    }

    /** URI.fragment is already decoded; decoding again corrupts literal percent escapes. */
    fun getRemark(uri: URI): String = uri.fragment.orEmpty().ifEmpty { "none" }

    fun isValidEndpoint(uri: URI): Boolean =
        !uri.hostWithoutBrackets.isNullOrBlank() && uri.port in 1..65535

    /**
     * Extracts query parameters from a URI.
     *
     * @param uri the URI to extract query parameters from
     * @return a map of query parameters
     */
    fun getQueryParam(uri: URI): Map<String, String> {
        // Split each pair on the first '=' only: RFC 3986 allows '=' inside a query value
        // (e.g. path=/ws?ed=2048 or base64 padding). Pairs without '=' carry no value; skip them.
        return uri.rawQuery.orEmpty().split("&")
            .filter { it.contains("=") }
            .associate { pair ->
                val (key, value) = pair.split("=", limit = 2)
                Utils.decodeURIComponent(key) to Utils.decodeURIComponent(value)
            }
    }

    /**
     * Populates a ProfileItem object with values from query parameters.
     *
     * @param config the ProfileItem object to populate
     * @param queryParam the query parameters to use for populating the ProfileItem
     */
    fun getItemFromQuery(config: ProfileItem, queryParam: Map<String, String>) {
        val requestedNetwork = queryParam["type"]
        config.network = if (requestedNetwork == NetworkType.MASQUE.type && config.configType != EConfigType.MASQUE) {
            NetworkType.TCP.type
        } else {
            requestedNetwork ?: NetworkType.TCP.type
        }
        config.headerType = queryParam["headerType"]
        config.host = queryParam["host"]
        config.path = queryParam["path"]

        if (config.network == NetworkType.XDRIVE.type) {
            config.endpoint = queryParam["endpoint"].nullIfBlank()
            config.service = queryParam["service"]
            config.secrets = queryParam["secrets"]
            config.template = queryParam["template"]
            config.s3 = queryParam["s3"]
            config.db = queryParam["db"]
            config.xdriveExtra = queryParam["extra"]
        }

        config.seed = queryParam["seed"]
        config.kcpMtu = queryParam["mtu"]?.toIntOrNull()
        config.kcpTti = queryParam["tti"]?.toIntOrNull()
        config.quicSecurity = queryParam["quicSecurity"]
        config.quicKey = queryParam["key"]
        config.mode = queryParam["mode"]
        config.serviceName = queryParam["serviceName"]
        config.authority = queryParam["authority"]
        config.xhttpMode = queryParam["mode"]
        if (config.network != NetworkType.XDRIVE.type) config.xhttpExtra = queryParam["extra"]
        config.finalMask = queryParam["fm"]

        config.security = queryParam["security"]
        if (config.security != AppConfig.TLS && config.security != AppConfig.REALITY) {
            config.security = null
        }
        // Support multiple possible query keys for allowInsecure like the C# implementation
        val allowInsecureKeys = arrayOf("insecure", "allowInsecure", "allow_insecure")
        config.insecure = allowInsecureKeys.any { queryParam[it] == "1" }
        config.sni = queryParam["sni"]
        config.fingerPrint = queryParam["fp"]
        config.alpn = queryParam["alpn"]
        config.echConfigList = queryParam["ech"]
        config.verifyPeerCertByName = queryParam["vcn"]
        config.pinnedCA256 = queryParam["pcs"]
        config.publicKey = queryParam["pbk"]
        config.shortId = queryParam["sid"]
        config.spiderX = queryParam["spx"]
        config.mldsa65Verify = queryParam["pqv"]
        config.flow = queryParam["flow"]
    }

    /**
     * Creates a map of query parameters from a ProfileItem object.
     *
     * @param config the ProfileItem object to create query parameters from
     * @return a map of query parameters
     */
    fun getQueryDic(config: ProfileItem): HashMap<String, String> {
        val dicQuery = HashMap<String, String>()
        dicQuery["security"] = config.security?.ifEmpty { "none" } ?: "none"
        config.sni.nullIfBlank()?.let { dicQuery["sni"] = it }
        config.alpn.nullIfBlank()?.let { dicQuery["alpn"] = it }
        config.echConfigList.nullIfBlank()?.let { dicQuery["ech"] = it }
        config.verifyPeerCertByName.nullIfBlank()?.let { dicQuery["vcn"] = it }
        config.pinnedCA256.nullIfBlank()?.let { dicQuery["pcs"] = it }
        config.fingerPrint.nullIfBlank()?.let { dicQuery["fp"] = it }
        config.publicKey.nullIfBlank()?.let { dicQuery["pbk"] = it }
        config.shortId.nullIfBlank()?.let { dicQuery["sid"] = it }
        config.spiderX.nullIfBlank()?.let { dicQuery["spx"] = it }
        config.mldsa65Verify.nullIfBlank()?.let { dicQuery["pqv"] = it }
        config.flow.nullIfBlank()?.let { dicQuery["flow"] = it }
        config.finalMask.nullIfBlank()?.let { dicQuery["fm"] = it }
        config.kcpMtu?.let { dicQuery["mtu"] = it.toString() }
        config.kcpTti?.let { dicQuery["tti"] = it.toString() }
        // Add two keys for compatibility: "insecure" and "allowInsecure"
        if (config.security == AppConfig.TLS) {
            val insecureFlag = if (config.insecure == true) "1" else "0"
            dicQuery["insecure"] = insecureFlag
            dicQuery["allowInsecure"] = insecureFlag
        }

        val networkType = NetworkType.fromString(config.network)
        dicQuery["type"] = networkType.type

        when (networkType) {
            NetworkType.TCP -> {
                dicQuery["headerType"] = config.headerType?.ifEmpty { "none" } ?: "none"
                config.host.nullIfBlank()?.let { dicQuery["host"] = it }
                if (config.headerType == AppConfig.HEADER_TYPE_HTTP) {
                    config.path.nullIfBlank()?.let { dicQuery["path"] = it }
                }
            }

            NetworkType.KCP -> {
                dicQuery["headerType"] = config.headerType?.ifEmpty { "none" } ?: "none"
                config.seed.nullIfBlank()?.let { dicQuery["seed"] = it }
                if (config.headerType == "dns") config.host.nullIfBlank()?.let { dicQuery["host"] = it }
            }

            NetworkType.WS, NetworkType.HTTP_UPGRADE -> {
                config.host.nullIfBlank()?.let { dicQuery["host"] = it }
                config.path.nullIfBlank()?.let { dicQuery["path"] = it }
            }

            NetworkType.XHTTP -> {
                config.host.nullIfBlank()?.let { dicQuery["host"] = it }
                config.path.nullIfBlank()?.let { dicQuery["path"] = it }
                config.xhttpMode.nullIfBlank()?.let { dicQuery["mode"] = it }
                config.xhttpExtra.nullIfBlank()?.let { dicQuery["extra"] = it }
            }

            NetworkType.HTTP, NetworkType.H2 -> {
                dicQuery["type"] = "http"
                config.host.nullIfBlank()?.let { dicQuery["host"] = it }
                config.path.nullIfBlank()?.let { dicQuery["path"] = it }
            }

            NetworkType.GRPC -> {
                config.mode.nullIfBlank()?.let { dicQuery["mode"] = it }
                config.authority.nullIfBlank()?.let { dicQuery["authority"] = it }
                config.serviceName.nullIfBlank()?.let { dicQuery["serviceName"] = it }
            }

            NetworkType.XDRIVE -> {
                config.endpoint.nullIfBlank()?.let { dicQuery["endpoint"] = it }
                config.service.nullIfBlank()?.let { dicQuery["service"] = it }
                config.xdriveExtra.nullIfBlank()?.let { dicQuery["extra"] = it }
                if (XdriveConfigValidator.usesSecrets(config.service.orEmpty())) {
                    config.secrets.nullIfBlank()?.let { dicQuery["secrets"] = it }
                }
                when (config.service) {
                    AppConfig.XDRIVE_SERVICE_TEMPLATE -> config.template.nullIfBlank()?.let { dicQuery["template"] = it }
                    AppConfig.XDRIVE_SERVICE_S3 -> config.s3.nullIfBlank()?.let { dicQuery["s3"] = it }
                    AppConfig.XDRIVE_SERVICE_DB -> config.db.nullIfBlank()?.let { dicQuery["db"] = it }
                }
            }

            else -> {}
        }

        return dicQuery
    }
}
