package com.v2ray.ang.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.LocaleList
import android.provider.Settings
import android.util.Base64
import android.util.Patterns
import android.webkit.URLUtil
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.v2ray.ang.AppConfig
import com.v2ray.ang.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.ServerSocket
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object Utils {

    private val IPV4_REGEX =
        Regex("^([01]?[0-9]?[0-9]|2[0-4][0-9]|25[0-5])\\.([01]?[0-9]?[0-9]|2[0-4][0-9]|25[0-5])\\.([01]?[0-9]?[0-9]|2[0-4][0-9]|25[0-5])\\.([01]?[0-9]?[0-9]|2[0-4][0-9]|25[0-5])$")

    /** Schemes that Xray's built-in DNS clients accept as a server address prefix. */
    private val CORE_DNS_PREFIXES = listOf("https", "tcp", "quic", "tls", "dot")

    /**
     * Parse a string to an integer with a default value.
     *
     * @param str The string to parse.
     * @param default The default value if parsing fails.
     * @return The parsed integer, or the default value if parsing fails.
     */
    fun parseInt(str: String?, default: Int = 0): Int = str?.toIntOrNull() ?: default

    /**
     * Get text from the clipboard.
     *
     * @param context The context to use.
     * @return The text from the clipboard, or an empty string if an error occurs.
     */
    fun getClipboard(context: Context): String {
        return try {
            val cmb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cmb.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to get clipboard content", e)
            ""
        }
    }

    /**
     * Set text to the clipboard.
     *
     * @param context The context to use.
     * @param content The text to set to the clipboard.
     */
    fun setClipboard(context: Context, content: String): Boolean = trySetClipboard(context, content)

    /** Allows callers that provide copy feedback to distinguish a failed platform write. */
    internal fun trySetClipboard(context: Context, content: String): Boolean = try {
        val cmb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipData = ClipData.newPlainText(null, content)
        cmb.setPrimaryClip(clipData)
        true
    } catch (e: Exception) {
        LogUtil.e(AppConfig.TAG, "Failed to set clipboard content", e)
        false
    }

    /**
     * Decode a base64 encoded string.
     *
     * @param text The base64 encoded string.
     * @return The decoded string, or an empty string if decoding fails.
     */
    fun decode(text: String?): String {
        return tryDecodeBase64(text) ?: text?.trimEnd('=')?.let { tryDecodeBase64(it) }.orEmpty()
    }

    /**
     * Try to decode a base64 encoded string.
     *
     * @param text The base64 encoded string.
     * @return The decoded string, or null if decoding fails.
     */
    private fun tryDecodeBase64(text: String?): String? {
        if (text.isNullOrEmpty()) return null

        try {
            return Base64.decode(text, Base64.NO_WRAP).toString(Charsets.UTF_8)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to decode standard base64", e)
        }
        try {
            return Base64.decode(text, Base64.NO_WRAP.or(Base64.URL_SAFE)).toString(Charsets.UTF_8)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to decode URL-safe base64", e)
        }
        return null
    }

    /**
     * Check if a string is a valid IP address.
     *
     * @param value The string to check.
     * @return True if the string is a valid IP address, false otherwise.
     */
    fun isIpAddress(value: String?): Boolean {
        val address = value?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if ('/' in address) {
            val parts = address.split('/')
            if (parts.size != 2) return false
            val prefix = parts[1].toIntOrNull() ?: return false
            val ip = parts[0]
            val maxPrefix = when {
                isIpv4Address(ip) -> 32
                isIpv6Address(ip) -> 128
                else -> return false
            }
            return prefix in 0..maxPrefix
        }

        return isIpv4Address(address) ||
            isIpv6Address(address) ||
            isIpv4Endpoint(address) ||
            isIpv6Endpoint(address)
    }

    private fun isIpv4Endpoint(value: String): Boolean {
        val separator = value.lastIndexOf(':')
        if (separator <= 0 || value.indexOf(':') != separator) return false
        val port = value.substring(separator + 1).toIntOrNull() ?: return false
        return port in 0..65535 && isIpv4Address(value.substring(0, separator))
    }

    private fun isIpv6Endpoint(value: String): Boolean {
        if (!value.startsWith('[')) return false
        val closingBracket = value.indexOf(']')
        if (closingBracket <= 1 || value.indexOf(']', closingBracket + 1) >= 0) return false
        val suffix = value.substring(closingBracket + 1)
        if (suffix.isNotEmpty()) {
            if (!suffix.startsWith(':')) return false
            val port = suffix.substring(1).toIntOrNull() ?: return false
            if (port !in 0..65535) return false
        }
        return isIpv6Address(value.substring(0, closingBracket + 1))
    }

    /**
     * Check if a string is a pure IP address (IPv4 or IPv6).
     *
     * @param value The string to check.
     * @return True if the string is a pure IP address, false otherwise.
     */
    fun isPureIpAddress(value: String): Boolean = isIpv4Address(value) || isIpv6Address(value)

    /**
     * Check if a string is a valid domain name.
     *
     * A valid domain name must not be an IP address and must be a valid URL format.
     *
     * @param input The string to check.
     * @return True if the string is a valid domain name, false otherwise.
     */
    fun isDomainName(input: String?): Boolean {
        if (input.isNullOrEmpty()) return false

        // Must not be an IP address and must be a valid URL format
        return !isPureIpAddress(input) && isValidUrl(input)
    }

    /**
     * Check if a string is a valid IPv4 address.
     *
     * @param value The string to check.
     * @return True if the string is a valid IPv4 address, false otherwise.
     */
    private fun isIpv4Address(value: String): Boolean {
        return IPV4_REGEX.matches(value)
    }

    /**
     * Check if a string is a valid IPv6 address.
     *
     * @param value The string to check.
     * @return True if the string is a valid IPv6 address, false otherwise.
     */
    private fun isIpv6Address(value: String): Boolean {
        var address = value
        if (address.startsWith('[')) {
            if (!address.endsWith(']') || address.indexOf(']', 1) != address.lastIndex) return false
            address = address.substring(1, address.lastIndex)
        } else if ('[' in address || ']' in address) {
            return false
        }
        if (address.isEmpty() || '%' in address) return false

        // IPv4-mapped and other IPv4-embedded IPv6 forms use two 16-bit groups for the tail.
        if ('.' in address) {
            val ipv4 = address.substringAfterLast(':')
            if (!isIpv4Address(ipv4)) return false
            val value32 = ipv4ToLong(ipv4)
            val ipv6Tail = "${(value32 shr 16).toString(16)}:${(value32 and 0xffff).toString(16)}"
            address = address.substringBeforeLast(':') + ":" + ipv6Tail
        }

        val compression = address.indexOf("::")
        if (compression >= 0 && address.indexOf("::", compression + 2) >= 0) return false

        fun groupCount(part: String): Int? {
            if (part.isEmpty()) return 0
            val groups = part.split(':')
            if (groups.any { group ->
                    group.isEmpty() || group.length > 4 || group.any { char ->
                        char !in '0'..'9' && char !in 'a'..'f' && char !in 'A'..'F'
                    }
                }
            ) {
                return null
            }
            return groups.size
        }

        if (compression < 0) return groupCount(address) == 8
        val left = groupCount(address.substring(0, compression)) ?: return false
        val right = groupCount(address.substring(compression + 2)) ?: return false
        return left + right < 8
    }

    /**
     * Check if a string is a CoreDNS address.
     *
     * @param s The string to check.
     * @return True if the string is a CoreDNS address, false otherwise.
     */
    fun isCoreDNSAddress(s: String): Boolean =
        s == "localhost" || CORE_DNS_PREFIXES.any { s.startsWith(it) }

    /**
     * Check if a string is a valid URL.
     *
     * @param value The string to check.
     * @return True if the string is a valid URL, false otherwise.
     */
    fun isValidUrl(value: String?): Boolean {
        if (value.isNullOrEmpty()) return false

        return try {
            Patterns.WEB_URL.matcher(value).matches() ||
                    Patterns.DOMAIN_NAME.matcher(value).matches() ||
                    URLUtil.isValidUrl(value)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to validate URL", e)
            false
        }
    }

    /**
     * Open a URI in a browser.
     *
     * @param context The context to use.
     * @param uriString The URI string to open.
     * @return Whether Android accepted the request to open the URI.
     */
    fun openUri(context: Context, uriString: String): Boolean = try {
        val uri = uriString.toUri()
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        true
    } catch (e: Exception) {
        LogUtil.e(AppConfig.TAG, "Failed to open URI", e)
        false
    }

    /**
     * Generate a UUID.
     *
     * @return A UUID string without dashes.
     */
    fun getUuid(): String = UUID.randomUUID().toString().replace("-", "")

    /**
     * Decode a "encodeURIComponent" string.
     *
     * @param url The "encodeURIComponent" string.
     * @return The decoded string, or the original string if decoding fails.
     */
    fun decodeURIComponent(url: String): String {
        return try {
            // Decode strictly according to RFC 3986 / encodeURIComponent semantics.
            // '+' is a literal plus and MUST NOT be interpreted as space.
            // Inputs using '+' for spaces are non-conforming and rejected deliberately
            // to avoid cross-language interoperability issues.
            URLDecoder.decode(url.replace("+", "%2B"), Charsets.UTF_8.toString())
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to decode encodeURIComponent", e)
            url
        }
    }

    /**
     * Encode a string to "encodeURIComponent" format.
     * 
     * @param url The string to encode.
     * @return The "encodeURIComponent" encoded string, or the original string if encoding fails.
     */
    fun encodeURIComponent(url: String): String {
        return try {
            // Replace '+' with '%20' to conform to encodeURIComponent semantics.
            URLEncoder.encode(url, Charsets.UTF_8.toString()).replace("+", "%20")
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to encode encodeURIComponent", e)
            url
        }
    }

    /**
     * Read text from an asset file.
     *
     * @param context The context to use.
     * @param fileName The name of the asset file.
     * @return The content of the asset file as a string.
     */
    fun readTextFromAssets(context: Context?, fileName: String): String {
        if (context == null) return ""

        return try {
            context.assets.open(fileName).bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to read asset file: $fileName", e)
            ""
        }
    }

    /**
     * Get the path to the user asset directory.
     *
     * @param context The context to use.
     * @return The path to the user asset directory.
     */
    fun userAssetPath(context: Context?): String {
        if (context == null) return ""

        return try {
            context.getDir(AppConfig.DIR_ASSETS, Context.MODE_PRIVATE).absolutePath
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to get user asset path", e)
            ""
        }
    }

    /**
     * Get the device ID for XUDP base key.
     *
     * @return The device ID for XUDP base key.
     */
    fun getDeviceIdForXUDPBaseKey(context: Context?): String {
        if (context == null) return ""
        return try {
            val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
                ?.takeIf { it.isNotBlank() }
                ?.toByteArray(Charsets.UTF_8)
                ?: return ""
            Base64.encodeToString(androidId.copyOf(32), Base64.NO_PADDING or Base64.URL_SAFE or Base64.NO_WRAP)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to generate device ID", e)
            ""
        }
    }

    /**
     * Get the IPv6 address in a formatted string.
     *
     * @param address The IPv6 address.
     * @return The formatted IPv6 address, or the original address if not valid.
     */
    fun getIpv6Address(address: String?): String {
        if (address.isNullOrEmpty()) return ""

        return if (isIpv6Address(address) && !address.contains('[') && !address.contains(']')) {
            "[$address]"
        } else {
            address
        }
    }

    /**
     * Get the system locale.
     *
     * @return The system locale.
     */
    fun getSysLocale(): Locale = LocaleList.getDefault().get(0) ?: Locale.getDefault()

    /**
     * Fix illegal characters in a URL.
     *
     * @param str The URL string.
     * @return The URL string with illegal characters replaced.
     */
    fun fixIllegalUrl(str: String): String {
        return str.replace(" ", "%20")
            .replace("|", "%7C")
    }

    /**
     * Find a random free port.
     *
     * @return A random free port.
     * @throws IOException If no free port is found.
     */
    fun findRandomFreePort(): Int {
        return ServerSocket(0).use { it.localPort }
    }

    /**
     * Check if a string is a valid subscription URL.
     *
     * @param value The string to check.
     * @return True if the string is a valid subscription URL, false otherwise.
     */
    fun isValidSubUrl(value: String?): Boolean {
        val url = value?.let { fixIllegalUrl(it).toHttpUrlOrNull() } ?: return false
        return url.isHttps || AppConfig.PRIVATE_IP_LIST.any { isIpInCidr(url.host, it) }
    }

    /** Receiver flags for same-UID IPC and system broadcasts. */
    fun receiverFlags(): Int = ContextCompat.RECEIVER_NOT_EXPORTED

    /**
     * Check if the package is Xray.
     *
     * @return True if the package is Xray, false otherwise.
     */
    fun isXray(): Boolean = BuildConfig.APPLICATION_ID.startsWith("com.v2ray.ang")

    /**
     * Check if an IPv4 address is within an IPv4 CIDR range
     *
     * @param ip The IPv4 address to check
     * @param cidr The IPv4 CIDR range (e.g., "192.168.1.0/24")
     * @return True if the IP is within the CIDR range, false otherwise
     */
    fun isIpInCidr(ip: String, cidr: String): Boolean {
        val parts = cidr.split('/')
        if (parts.size != 2 || !isIpv4Address(ip) || !isIpv4Address(parts[0])) return false

        val prefixLength = parts[1].toIntOrNull()?.takeIf { it in 0..32 } ?: return false
        val mask = if (prefixLength == 0) 0L else (-1L shl (32 - prefixLength))
        return (ipv4ToLong(ip) and mask) == (ipv4ToLong(parts[0]) and mask)
    }

    private fun ipv4ToLong(ip: String): Long {
        return ip.split('.').fold(0L) { result, octet -> (result shl 8) or octet.toLong() }
    }

    /**
     * Format a timestamp (milliseconds since epoch) into a date string.
     * Returns empty string for null or non-positive timestamps.
     * @param ts timestamp in milliseconds or null
     * @param pattern SimpleDateFormat pattern, default "yyyy-MM-dd HH:mm"
     */
    fun formatTimestamp(ts: Long?, pattern: String = "yyyy-MM-dd HH:mm", locale: Locale = Locale.getDefault()): String {
        if (ts == null || ts <= 0L) return ""
        return try {
            val sdf = SimpleDateFormat(pattern, locale)
            sdf.format(Date(ts))
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to format timestamp", e)
            ""
        }
    }
}
