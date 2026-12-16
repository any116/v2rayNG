package com.v2ray.ang.util

import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.LOOPBACK
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.dto.network.UrlContentRequest
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.net.IDN
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.util.concurrent.TimeUnit

object HttpUtil {

    /**
     * The single connection pool and task dispatcher shared by every request in this process.
     */
    val sharedClient: OkHttpClient by lazy { OkHttpClient() }

    /**
     * Convert only the URL authority's hostname to IDN ASCII, preserving credentials and request data.
     *
     * @param str The URL string to convert (can contain non-ASCII characters in the domain).
     * @return The URL string with only its hostname converted to ASCII-compatible format.
     */
    fun toIdnUrl(str: String): String {
        val host = URL(str).host
        if (host.all { it.code < 128 }) return str
        val asciiHost = IDN.toASCII(host, IDN.ALLOW_UNASSIGNED)
        if (host == asciiHost) return str

        val schemeEnd = str.indexOf("://")
        if (schemeEnd < 0) return str
        val authorityStart = schemeEnd + 3
        val authorityEnd = str.indexOfAny(charArrayOf('/', '?', '#'), authorityStart)
            .takeIf { it >= 0 } ?: str.length
        val authority = str.substring(authorityStart, authorityEnd)
        val hostStart = authority.lastIndexOf('@') + 1
        val portSeparator = authority.indexOf(':', hostStart)
            .takeIf { it >= 0 } ?: authority.length
        val sourceHost = authority.substring(hostStart, portSeparator)
        if (sourceHost != host) return str

        val absoluteHostStart = authorityStart + hostStart
        return str.replaceRange(absoluteHostStart, absoluteHostStart + sourceHost.length, asciiHost)
    }

    /**
     * Converts a Unicode domain name to its IDN (Punycode, ASCII Compatible Encoding) format.
     * If the input is an IP address or already an ASCII domain, returns the original string.
     *
     * @param domain The domain string to convert (can include non-ASCII internationalized characters).
     * @return The domain in ASCII-compatible (Punycode) format, or the original string if input is an IP or already ASCII.
     */
    fun toIdnDomain(domain: String): String {
        // Return as is if it's a pure IP address (IPv4 or IPv6) or already ASCII (plain or punycode).
        if (Utils.isPureIpAddress(domain) || domain.all { it.code < 128 }) return domain
        return IDN.toASCII(domain, IDN.ALLOW_UNASSIGNED)
    }

    /**
     * Resolves a hostname to an IP address, returns original input if it's already an IP
     *
     * @param host The hostname or IP address to resolve
     * @param ipv6Preferred Whether to prefer IPv6 addresses, defaults to false
     * @return The resolved IP address or the original input (if it's already an IP or resolution fails)
     */
    fun resolveHostToIP(host: String, ipv6Preferred: Boolean = false): List<String>? {
        // An address that is already an IP needs no resolution.
        if (Utils.isPureIpAddress(host)) return null
        try {
            val addresses = InetAddress.getAllByName(host)
            if (addresses.isEmpty()) return null

            val sortedAddresses = if (ipv6Preferred) {
                addresses.sortedByDescending { it is Inet6Address }
            } else {
                addresses.sortedBy { it is Inet6Address }
            }
            val ipList = sortedAddresses.mapNotNull { it.hostAddress }
            LogUtil.i(AppConfig.TAG, "Resolved IPs for $host: ${ipList.joinToString()}")
            return ipList
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to resolve host to IP", e)
            return null
        }
    }


    /**
     * Retrieves the content of a URL as a string.
     *
     * @param url The URL to fetch content from.
     * @param timeout The timeout value in milliseconds.
     * @param httpPort The HTTP port to use.
     * @return The content of the URL as a string.
     */
    fun getUrlContent(request: UrlContentRequest): String? {
        val url = request.url ?: return null
        val client = buildOkHttpClient(request.timeout, request.httpPort, request.proxyUsername, request.proxyPassword, followRedirects = true)
        val requestBuilder = Request.Builder()
            .url(url)
            .get()
            .header("Connection", "close")
        return try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    LogUtil.w(AppConfig.TAG, "Failed to get URL content, code=${response.code}")
                    return null
                }
                response.body.string()
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to get URL content", e)
            null
        }
    }

    /** Streams a subscription to a disposable spool; [checkActive] keeps long downloads cancellable. */
    @Throws(IOException::class)
    fun downloadUrlContentWithUserAgent(
        request: UrlContentRequest,
        target: File,
        checkActive: () -> Unit = {},
        maxChars: Long = AppConfig.MAX_IMPORT_CONTENT_CHARS
    ): Long = readUrlContentWithUserAgent(request) { body ->
        if (body != null && body.contentLength() > maxChars) {
            throw IOException("Response body exceeds import limit")
        }
        target.bufferedWriter().use { output ->
            // charStream honors the response charset/BOM just like the former body.string().
            body?.charStream()?.use { input ->
                val buffer = CharArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    checkActive()
                    val size = input.read(buffer)
                    if (size < 0) break
                    if (total + size > maxChars) throw IOException("Response body exceeds import limit")
                    output.write(buffer, 0, size)
                    total += size
                }
                total
            } ?: 0L
        }
    }

    private fun <T> readUrlContentWithUserAgent(request: UrlContentRequest, consume: (ResponseBody?) -> T): T {
        var currentUrl = request.url
        var redirects = 0
        val maxRedirects = 3
        // Subscription credentials and custom headers must remain within the original origin.
        val originalUrl = (request.url ?: throw IOException("Subscription URL is missing")).toHttpUrl()
        val headersMap = JsonUtil.parseHeadersToMap(request.requestHeaders)

        while (redirects++ < maxRedirects) {
            val requestUrl = currentUrl ?: throw IOException("Subscription URL is missing")
            val client = buildOkHttpClient(request.timeout, request.httpPort, request.proxyUsername, request.proxyPassword, followRedirects = false)
            val finalUserAgent = request.userAgent?.takeIf { it.isNotBlank() } ?: "v2rayNG/${BuildConfig.VERSION_NAME}"
            val requestBuilder = Request.Builder()
                .url(requestUrl)
                .get()
                .header("User-agent", finalUserAgent)
                .header("Connection", "close")

            val targetUrl = requestUrl.toHttpUrl()
            val sameOrigin = targetUrl.scheme == originalUrl.scheme &&
                targetUrl.host == originalUrl.host &&
                targetUrl.port == originalUrl.port

            if (sameOrigin) {
                applyEmbeddedBasicAuthHeader(requestUrl, requestBuilder)
                for ((key, value) in headersMap) {
                    LogUtil.d(AppConfig.TAG, "Adding custom header: $key")
                    // Keep the request usable when a custom header is malformed.
                    val _ = runCatching { requestBuilder.header(key, value) }
                }
            }

            client.newCall(requestBuilder.build()).execute().use { response ->
                when {
                    response.isRedirect -> {
                        val location = response.header("Location")
                        if (location.isNullOrEmpty()) {
                            throw IOException("Redirect location not found")
                        }
                        val nextUrl = resolveLocation(requestUrl, location)
                            ?.toHttpUrlOrNull()
                            ?: throw IOException("Failed to resolve redirect location")
                        if (targetUrl.isHttps && !nextUrl.isHttps) {
                            throw IOException("HTTPS to HTTP redirect is not allowed")
                        }
                        currentUrl = nextUrl.toString()
                        continue
                    }

                    response.isSuccessful -> {
                        return consume(response.body)
                    }

                    else -> {
                        throw IOException("Request failed with status code ${response.code}")
                    }
                }
            }
        }
        throw IOException("Too many redirects")
    }

    private fun applyEmbeddedBasicAuthHeader(rawUrl: String, requestBuilder: Request.Builder) {
        val userInfo = runCatching { URL(rawUrl).userInfo }.getOrNull() ?: return
        val user = userInfo.substringBefore(':')
        val pass = if (':' in userInfo) userInfo.substringAfter(':') else ""
        requestBuilder.header(
            "Authorization",
            Credentials.basic(decodeOrRaw(user), decodeOrRaw(pass)),
        )
    }

    private fun decodeOrRaw(value: String): String =
        runCatching { Utils.decodeURIComponent(value) }.getOrDefault(value)

    private fun buildOkHttpClient(
        timeout: Int,
        httpPort: Int,
        proxyUsername: String?,
        proxyPassword: String?,
        followRedirects: Boolean
    ): OkHttpClient {
        val builder = sharedClient.newBuilder()
            .connectTimeout(timeout.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeout.toLong(), TimeUnit.MILLISECONDS)
            .followRedirects(followRedirects)
            .followSslRedirects(followRedirects)

        RootCertificateManager.configure(builder)

        if (httpPort != 0) {
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(LOOPBACK, httpPort)))
            if (!proxyUsername.isNullOrBlank() && !proxyPassword.isNullOrBlank()) {
                builder.proxyAuthenticator { _, response ->
                    // Retrying a request that already carried credentials would loop forever.
                    if (response.request.header("Proxy-Authorization") != null) return@proxyAuthenticator null
                    response.request.newBuilder()
                        .header("Proxy-Authorization", Credentials.basic(proxyUsername, proxyPassword))
                        .build()
                }
            }
        }

        return builder.build()
    }

    private fun resolveLocation(baseUrl: String, raw: String): String? =
        runCatching {
            val locUri = URI(raw)
            val resolved = if (locUri.isAbsolute) locUri else URI(baseUrl).resolve(locUri)
            resolved.toURL().toString()
        }.getOrNull()
            ?: runCatching { URL(raw).toString() }.getOrNull()
            ?: runCatching { URL(URL(baseUrl), raw).toString() }.getOrNull()

    fun downloadToFile(
        request: UrlContentRequest,
        targetFile: File
    ): Boolean {
        val url = request.url ?: return false
        val client = buildOkHttpClient(request.timeout, request.httpPort, request.proxyUsername, request.proxyPassword, followRedirects = true)
        val requestBuilder = Request.Builder()
            .url(url)
            .get()
            .header("Connection", "close")

        return try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    LogUtil.w(AppConfig.TAG, "Failed to download file, code=${response.code}, url=$url")
                    return false
                }
                response.body.byteStream().use { input ->
                    targetFile.outputStream().use { output -> input.copyTo(output) }
                }
                true
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to download file: $url", e)
            false
        }
    }
}
