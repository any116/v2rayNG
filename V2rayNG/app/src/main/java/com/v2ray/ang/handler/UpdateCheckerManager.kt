package com.v2ray.ang.handler

import android.os.Build
import com.v2ray.ang.AppConfig
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.dto.network.UrlContentRequest
import com.v2ray.ang.dto.update.GitHubRelease
import com.v2ray.ang.dto.update.UpdateInfo
import com.v2ray.ang.extension.network.concatUrl
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import java.math.BigInteger

object UpdateCheckerManager {
    internal suspend fun checkForUpdate(includePreRelease: Boolean): UpdateInfo? {
        val url = if (includePreRelease) {
            AppConfig.APP_API_URL
        } else {
            AppConfig.APP_API_URL.concatUrl("latest")
        }

        val proxyUsername = SettingsManager.getSocksUsername()
        val proxyPassword = SettingsManager.getSocksPassword()

        var response = HttpUtil.getUrlContent(
            UrlContentRequest(
                url = url,
                timeout = 5000
            )
        )
        if (response.isNullOrEmpty()) {
            val httpPort = SettingsManager.getHttpPort()
            check(httpPort != 0) { "Failed to get response" }
            response = HttpUtil.getUrlContent(
                UrlContentRequest(
                    url = url,
                    timeout = 5000,
                    httpPort = httpPort,
                    proxyUsername = proxyUsername,
                    proxyPassword = proxyPassword
                )
            )
                ?: throw IllegalStateException("Failed to get response")
        }

        val latestRelease = if (includePreRelease) {
            JsonUtil.fromJsonSafe(response, Array<GitHubRelease>::class.java)
                ?.firstOrNull()
                ?: throw IllegalStateException("No pre-release found")
        } else {
            JsonUtil.fromJsonSafe(response, GitHubRelease::class.java)
                ?: throw IllegalStateException("Invalid release response")
        }

        val latestVersion = latestRelease.tagName.removePrefix("v")
        if (compareVersions(latestVersion, BuildConfig.VERSION_NAME) <= 0) return null

        LogUtil.i(AppConfig.TAG, "Found new version: $latestVersion (current: ${BuildConfig.VERSION_NAME})")
        return UpdateInfo(
            version = latestVersion,
            releaseNotes = latestRelease.body.orEmpty(),
            downloadUrl = getDownloadUrl(latestRelease, Build.SUPPORTED_ABIS.toList())
        )
    }

    internal fun compareVersions(version1: String, version2: String): Int {
        val v1 = version1.trim().removePrefix("v").removePrefix("V").substringBefore('+').split('-', limit = 2)
        val v2 = version2.trim().removePrefix("v").removePrefix("V").substringBefore('+').split('-', limit = 2)
        val core1 = v1[0].split('.').map(String::toBigInteger)
        val core2 = v2[0].split('.').map(String::toBigInteger)
        for (i in 0 until maxOf(core1.size, core2.size)) {
            val order = core1.getOrElse(i) { BigInteger.ZERO }.compareTo(core2.getOrElse(i) { BigInteger.ZERO })
            if (order != 0) return order
        }
        val pre1 = v1.getOrNull(1)?.split('.')
        val pre2 = v2.getOrNull(1)?.split('.')
        if (pre1 == null) return if (pre2 == null) 0 else 1
        if (pre2 == null) return -1
        for (i in 0 until minOf(pre1.size, pre2.size)) {
            val a = pre1[i]
            val b = pre2[i]
            val numericA = a.isNotEmpty() && a.all { it in '0'..'9' }
            val numericB = b.isNotEmpty() && b.all { it in '0'..'9' }
            val order = when {
                numericA && numericB -> a.toBigInteger().compareTo(b.toBigInteger())
                numericA -> -1
                numericB -> 1
                else -> a.compareTo(b)
            }
            if (order != 0) return order
        }
        return pre1.size.compareTo(pre2.size)
    }

    private fun getDownloadUrl(release: GitHubRelease, abis: List<String>): String {
        val fdroid = BuildConfig.APPLICATION_ID.contains("fdroid", ignoreCase = true)
        for (abi in (abis + "universal").distinct()) {
            val asset = release.assets.firstOrNull {
                it.name.endsWith("_${abi}.apk", ignoreCase = true)
                    && it.name.contains("fdroid", ignoreCase = true) == fdroid
                    && it.browserDownloadUrl.isNotBlank()
            }
            if (asset != null) return asset.browserDownloadUrl
        }
        throw IllegalStateException("No compatible APK found")
    }
}
