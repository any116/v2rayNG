package com.v2ray.ang.util

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import com.v2ray.ang.AppConfig.TLS
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_DB
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_GOOGLE_DRIVE
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_LOCAL
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_S3
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_TEMPLATE
import java.net.URI

/** Pure validation helpers shared by the editor and runtime config builder. */
internal object XdriveConfigValidator {

    val services = setOf(
        XDRIVE_SERVICE_LOCAL,
        XDRIVE_SERVICE_GOOGLE_DRIVE,
        XDRIVE_SERVICE_S3,
        XDRIVE_SERVICE_DB,
        XDRIVE_SERVICE_TEMPLATE
    )

    private val strictJson = GsonBuilder().setStrictness(Strictness.STRICT).create()
    private val tuningFields = setOf(
        "segmentBytes", "flushIntervalMs", "pollIntervalMs", "maxPollIntervalMs",
        "sessionTtlSeconds", "concurrency", "eagerWindowMs", "holeTimeoutMs"
    )
    private val dbNumbers = setOf(
        "maxOpenConns", "maxIdleConns", "prefetchCount", "prefetchBytes", "deleteBatchSize"
    )
    private val sqlTablePattern = Regex("^[A-Za-z_][A-Za-z0-9_]{0,62}$")

    private fun parseObject(value: String): JsonObject? = try {
        strictJson.fromJson(value, JsonObject::class.java)
    } catch (_: JsonParseException) {
        null
    }

    private fun JsonElement.isUInt(): Boolean =
        isJsonPrimitive && asJsonPrimitive.isNumber && asString.toUIntOrNull() != null

    /** Extra only supplies tuning; it cannot replace the backend settings or credentials. */
    fun parseExtra(value: String): JsonObject? = parseObject(value)?.takeIf { obj ->
        obj.entrySet().all { (name, setting) ->
            when (name) {
                "xmux" -> setting.isJsonObject && isValidXmux(setting.asJsonObject)
                in tuningFields -> setting.isUInt()
                else -> false
            }
        }
    }

    private val xmuxRanges = setOf(
        "maxConnections", "maxConcurrency", "cMaxReuseTimes", "hMaxRequestTimes", "hMaxReusableSecs"
    )

    /** Mirrors the core: the two connection limits are exclusive, ranges are "from[-to]". */
    private fun isValidXmux(xmux: JsonObject): Boolean {
        var positiveLimits = 0
        for ((name, value) in xmux.entrySet()) {
            if (!value.isJsonPrimitive) return false
            if (name == "hKeepAlivePeriod") {
                if (value.asString.toLongOrNull() !in 0..Int.MAX_VALUE.toLong()) return false
                continue
            }
            if (name !in xmuxRanges) return false
            val bounds = value.asString.split('-').map { it.toIntOrNull() ?: return false }
            if (bounds.size > 2 || bounds.any { it < 0 } || bounds[0] > bounds.last()) return false
            if (name in setOf("maxConnections", "maxConcurrency") && bounds.last() > 0) positiveLimits++
        }
        return positiveLimits <= 1
    }

    fun usesSecrets(service: String): Boolean = when (service) {
        XDRIVE_SERVICE_GOOGLE_DRIVE, XDRIVE_SERVICE_S3, XDRIVE_SERVICE_DB, XDRIVE_SERVICE_TEMPLATE -> true
        else -> false
    }

    /** Parses single-line comma-separated credentials. Empty positions are not shifted. */
    fun parseSecrets(value: String?): List<String>? {
        if (value == null) return emptyList()
        if ('\n' in value || '\r' in value) return null
        val parts = mutableListOf<String>()
        var index = 0
        while (true) {
            while (index < value.length && value[index].isWhitespace()) index++
            if (index < value.length && value[index] == '"') {
                index++
                val part = StringBuilder()
                while (true) {
                    if (index == value.length) return null
                    val char = value[index++]
                    if (char == '"') {
                        if (index == value.length || value[index] != '"') break
                        index++
                    }
                    part.append(char)
                }
                parts.add(part.toString())
                while (index < value.length && value[index].isWhitespace()) index++
                if (index < value.length && value[index] != ',') return null
            } else {
                val end = value.indexOf(',', index).takeIf { it >= 0 } ?: value.length
                parts.add(value.substring(index, end).trim())
                index = end
            }
            if (index == value.length) return parts.dropLastWhile(String::isEmpty)
            index++
        }
    }

    fun isValidGoogleDriveSecrets(credentials: List<String>): Boolean =
        credentials.size == 3 && credentials.all(String::isNotBlank)

    /** S3 credentials are positional: a blank required slot must not shift the session token. */
    fun isValidS3Secrets(credentials: List<String>): Boolean {
        return credentials.size in 2..3 && credentials[0].isNotEmpty() && credentials[1].isNotEmpty() &&
            credentials.all(::isValidHeaderValue) && credentials[0].none { it in "/ ,\t" }
    }

    private fun parseEndpoint(raw: String?): URI? {
        if (raw.isNullOrBlank()) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (uri.scheme == null || uri.host.isNullOrBlank() || uri.rawUserInfo != null || uri.rawQuery != null ||
            uri.rawFragment != null || uri.rawAuthority?.endsWith(':') == true ||
            (uri.port != -1 && uri.port !in 1..65535)
        ) return null
        return uri
    }

    fun isValidS3Endpoint(value: String?): Boolean {
        val uri = parseEndpoint(value) ?: return false
        if (uri.scheme.lowercase() !in setOf("http", "https") || uri.rawPath.contains("%2f", true)) return false
        return uri.path.length <= 1 || isValidS3Name(uri.path.removePrefix("/").removeSuffix("/"))
    }

    fun isValidS3(value: String?): Boolean {
        if (value.isNullOrBlank()) return true
        val config = parseObject(value) ?: return false
        return config.entrySet().all { (name, field) ->
            if (!field.isJsonPrimitive || !field.asJsonPrimitive.isString) return@all false
            val text = field.asString
            when (name) {
                "region" -> isValidHeaderValue(text) && text.none { it in "/, \t" }
                "prefix" -> text.isEmpty() || isValidS3Name(text.removeSuffix("/"))
                else -> false
            }
        }
    }

    enum class DbType { SQL, REDIS }

    fun dbType(value: String?): DbType? {
        val uri = parseEndpoint(value) ?: return null
        if ('%' in uri.toString()) return null
        val path = uri.path.removePrefix("/")
        return when (uri.scheme.lowercase()) {
            "redis" -> {
                if (path.any { it !in '0'..'9' } || path.toIntOrNull() == null) return null
                DbType.REDIS
            }
            "mysql", "postgres" -> {
                val parts = path.split('/', limit = 2)
                if (parts.size != 2 || !isValidDbPart(parts[0]) || !sqlTablePattern.matches(parts[1])) return null
                DbType.SQL
            }
            else -> null
        }
    }

    private fun isValidDbPart(value: String): Boolean =
        value.isNotEmpty() && value != "." && value != ".." && value.toByteArray().size <= 128 &&
            value.none { it in "/\\{}\u0000\r\n " }

    fun isValidDbSecrets(type: DbType, credentials: List<String>): Boolean = when (type) {
        DbType.REDIS -> credentials.size in 1..2 && credentials.all(String::isNotEmpty)
        DbType.SQL -> credentials.size == 2 && credentials.all { it.isNotEmpty() && '\u0000' !in it }
    }

    fun isValidDb(type: DbType, value: String?): Boolean {
        if (value.isNullOrBlank()) return true
        val config = parseObject(value) ?: return false
        val redis = type == DbType.REDIS
        for ((name, field) in config.entrySet()) {
            if (!field.isJsonPrimitive) return false
            when (name) {
                "prefix" -> {
                    if (!field.asJsonPrimitive.isString) return false
                    if (field.asString.isNotEmpty() && (!redis || !isValidDbPart(field.asString))) return false
                }
                "autoCreateTable" -> if (redis || !field.asJsonPrimitive.isBoolean) return false
                "disablePrefetch" -> if (!field.asJsonPrimitive.isBoolean || (redis && field.asBoolean)) return false
                in dbNumbers -> if (!field.isUInt() || (redis && field.asLong != 0L)) return false
                else -> return false
            }
        }
        if (redis) return true
        fun option(name: String, default: Long) = config.get(name)?.asLong?.takeUnless { it == 0L } ?: default
        if (option("deleteBatchSize", 8L) > 64L) return false
        if (config.get("disablePrefetch")?.asBoolean != true) {
            val count = option("prefetchCount", 8L)
            val bytes = option("prefetchBytes", 4L shl 20)
            if (count > 32L || bytes > (8L shl 20) || bytes < count) return false
        }
        val open = option("maxOpenConns", 8L)
        val idle = option("maxIdleConns", minOf(4L, open))
        return open <= 128L && idle <= open
    }

    fun usesH3(security: String?, alpn: String?): Boolean =
        security == TLS && alpn?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } == listOf("h3")

    /**
     * Mirrors the core's XDRIVE mask limits: over h3 to Google Drive only "noise" survives, and
     * the h3 QUIC parameters accept "bbr" or "reno" but never a brutal congestion override.
     */
    fun isValidFinalMask(value: String?, h3: Boolean, googleDrive: Boolean): Boolean {
        if (value.isNullOrBlank()) return true
        val mask = parseObject(value) ?: return false
        if (!h3) return true
        val quic = mask.get("quicParams")
        if (quic != null && !quic.isJsonObject) return false
        val congestion = quic?.asJsonObject?.get("congestion")
        if (congestion != null) {
            if (!congestion.isJsonPrimitive || !congestion.asJsonPrimitive.isString) return false
            if (congestion.asString.lowercase() !in setOf("bbr", "reno")) return false
        }
        if (!googleDrive) return true
        val udp = mask.get("udp") ?: return true
        if (!udp.isJsonArray) return false
        return udp.asJsonArray.all { entry ->
            val type = entry.takeIf { it.isJsonObject }?.asJsonObject?.get("type") ?: return@all false
            type.isJsonPrimitive && type.asJsonPrimitive.isString && type.asString.lowercase() == "noise"
        }
    }

    private fun isValidHeaderValue(value: String): Boolean = value.all {
        it == '\t' || (it >= ' ' && it != '\u007f')
    }

    private fun isValidS3Name(value: String): Boolean =
        value.none { it < ' ' || it == '\u007f' || it == '\\' } &&
            value.split('/').all { it.isNotEmpty() && it != "." && it != ".." }

    /**
     * Validates the portion of the template schema that XDRIVE requires before runtime use.
     * Full URL, HTTP and RE2 validation remains the core's responsibility.
     */
    fun isValidTemplate(value: String?): Boolean {
        val template = JsonUtil.parseString(value) ?: return false
        val requiredOperations = listOf("put", "get", "delete", "list")
        if (requiredOperations.any { operation ->
                val config = template.get(operation)?.takeIf { it.isJsonObject }?.asJsonObject
                    ?: return@any true
                val url = config.get("url")
                url == null || !url.isJsonPrimitive || !url.asJsonPrimitive.isString || url.asString.isBlank()
            }
        ) {
            return false
        }

        val list = template.getAsJsonObject("list")
        list.get("nextPagePath")?.let {
            if (!it.isJsonPrimitive || !it.asJsonPrimitive.isString) return false
            if (it.asString.isNotEmpty() && "{pageToken}" !in list.get("url").asString) return false
        }
        val namesRegex = list.get("namesRegex") ?: return false
        if (!namesRegex.isJsonPrimitive || !namesRegex.asJsonPrimitive.isString || namesRegex.asString.isBlank()) {
            return false
        }
        return hasCaptureGroup(namesRegex.asString)
    }

    /** XDRIVE uses Go RE2; avoid Java's regex dialect for this lightweight capture check. */
    private fun hasCaptureGroup(pattern: String): Boolean {
        var escaped = false
        var inCharacterClass = false
        var inQuotedLiteral = false
        var index = 0
        while (index < pattern.length) {
            val char = pattern[index]
            if (inQuotedLiteral) {
                if (char == '\\' && index + 1 < pattern.length && pattern[index + 1] == 'E') {
                    inQuotedLiteral = false
                    index += 2
                } else {
                    index++
                }
                continue
            }
            if (escaped) {
                escaped = false
                if (char == 'Q') inQuotedLiteral = true
                index++
                continue
            }
            when {
                char == '\\' -> escaped = true
                char == '[' -> inCharacterClass = true
                char == ']' && inCharacterClass -> inCharacterClass = false
                char == '(' && !inCharacterClass -> {
                    if (pattern.startsWith("(?P<", index) || pattern.startsWith("(?<", index)) return true
                    if (!pattern.startsWith("(?", index)) return true
                }
            }
            index++
        }
        return false
    }
}
