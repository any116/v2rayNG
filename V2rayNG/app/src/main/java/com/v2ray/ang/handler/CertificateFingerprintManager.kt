package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.settings.Prefs
import com.v2ray.ang.dto.network.CertSha256Request
import com.v2ray.ang.dto.network.CertSha256Result
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import libv2ray.Libv2ray
import java.net.URI

object CertificateFingerprintManager {
    private const val TIMEOUT_MS = 5000L

    fun fetchForManualFill(profile: ProfileItem): String? {
        val request = buildRequest(profile) ?: return null
        val result = if (usesQuicCertificate(profile)) {
            fetch("quic", request) { Libv2ray.fetchQuicCertSha256(it) }
        } else {
            fetch("tls", request) { Libv2ray.fetchTlsCertSha256(it) }
        }

        return result
            ?.takeIf { it.error.isBlank() }
            ?.sha256
            ?.takeIf { it.isNotBlank() }
    }

    private fun buildRequest(profile: ProfileItem): CertSha256Request? {
        if (!isFetchable(profile)) return null

        val server = profile.server?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val portText = profile.serverPort.orEmpty().trim()
        val port = if (portText.isEmpty()) {
            AppConfig.DEFAULT_PORT
        } else {
            portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        }

        return CertSha256Request(
            address = resolveDialAddress(server),
            port = port,
            serverName = inferServerName(profile) ?: server.takeUnless(Utils::isPureIpAddress),
            timeoutMs = TIMEOUT_MS
        )
    }

    private fun isFetchable(profile: ProfileItem): Boolean {
        return profile.configType == EConfigType.HYSTERIA2 || profile.security == AppConfig.TLS
    }

    private fun usesQuicCertificate(profile: ProfileItem): Boolean {
        if (profile.configType == EConfigType.HYSTERIA2) return true
        if (profile.configType != EConfigType.MASQUE) return false
        val alpn = profile.alpn?.split(',')?.map { it.trim().lowercase() }.orEmpty()
        return "h3" in alpn || "h2" !in alpn
    }

    private fun fetch(
        type: String,
        request: CertSha256Request,
        fetcher: (String) -> String,
    ): CertSha256Result? {
        return try {
            JsonUtil.fromJsonSafe(fetcher(JsonUtil.toJson(request)), CertSha256Result::class.java)
        } catch (e: UnsatisfiedLinkError) {
            LogUtil.e(AppConfig.TAG, "Fetch $type cert SHA-256 API missing in libv2ray", e)
            null
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Fetch $type cert SHA-256 failed", e)
            null
        }
    }

    private fun resolveDialAddress(server: String): String {
        if (Utils.isPureIpAddress(server) || !Utils.isDomainName(server)) return server

        val preferIpv6 = Prefs.bool(AppConfig.PREF_PREFER_IPV6, false)
        return HttpUtil.resolveHostToIP(server, preferIpv6)
            ?.firstOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: server
    }

    private fun inferServerName(profile: ProfileItem): String? {
        val sni = profile.sni?.trim()?.takeIf { it.isNotEmpty() }
        if (sni != null && !Utils.isPureIpAddress(sni)) return sni
        if (profile.configType == EConfigType.MASQUE) {
            if (profile.masqueWarp) return AppConfig.MASQUE_WARP_SNI
            val rawHost = profile.host?.trim()?.takeIf { it.isNotBlank() }
            val host = rawHost?.let {
                runCatching { URI("https://$it").host }.getOrNull()
                    ?: it.substringBefore(':')
            }?.takeIf { it.isNotBlank() }
            if (host != null && !Utils.isPureIpAddress(host)) return host
        }
        return null
    }
}
