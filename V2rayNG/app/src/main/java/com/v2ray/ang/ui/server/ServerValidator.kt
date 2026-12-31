package com.v2ray.ang.ui.server

import androidx.annotation.StringRes
import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.TLS
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_DB
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_GOOGLE_DRIVE
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_S3
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_TEMPLATE
import com.v2ray.ang.R
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.extension.text.nullIfBlank
import com.v2ray.ang.ui.base.BaseText
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.MultiplexPolicy
import com.v2ray.ang.util.Utils
import com.v2ray.ang.util.XdriveConfigValidator
import java.net.URI

/**
 * Centralised validation rules for the server configuration screen.
 * Context-free, side-effect-free and unit-testable.
 *
 * Field-level failures come back as a [ServerFieldError] map so the editor can paint
 * inline errors instead of relying on transient toasts. Failures that don't map to a
 * specific field still return a [BaseText] for the toast pipeline.
 */
internal object ServerValidator {

    /** A validation failure attributed to one editor field. */
    data class ServerFieldError(val field: ServerField, @StringRes val messageRes: Int)

    /**
     * Field-level checks. Returns every failing field, so all blank values are flagged
     * in one save attempt instead of one at a time.
     */
    fun validateForm(configType: EConfigType, form: ServerForm): Map<ServerField, Int> {
        val errors = mutableMapOf<ServerField, Int>()
        if (form.remarks.isBlank()) {
            errors[ServerField.REMARKS] = R.string.server_lab_remarks
        }
        if (form.address.isBlank()) {
            errors[ServerField.ADDRESS] = R.string.server_lab_address
        }
        if ((form.port.toIntOrNull() ?: 0) !in 1..65535) {
            errors[ServerField.PORT] = R.string.server_lab_port
        }
        if (form.password.isBlank()) {
            when (configType) {
                EConfigType.VMESS, EConfigType.VLESS ->
                    errors[ServerField.PASSWORD] = R.string.server_lab_id
                EConfigType.TROJAN, EConfigType.SHADOWSOCKS, EConfigType.HYSTERIA2 ->
                    errors[ServerField.PASSWORD] = R.string.server_lab_id3
                EConfigType.MASQUE -> if (!form.masqueWarpEnabled && !hasMasqueAuthorization(form.masqueHeaders)) {
                    errors[ServerField.PASSWORD] = R.string.server_lab_masque_password
                }
                else -> Unit
            }
        }
        if (configType == EConfigType.MASQUE && !form.masqueWarpEnabled &&
            form.password.isNotBlank() && form.username.isBlank()
        ) {
            errors[ServerField.USERNAME] = R.string.server_lab_masque_user
        }
        if (configType == EConfigType.MASQUE && !form.masqueWarpEnabled && form.username.contains(':')) {
            errors[ServerField.USERNAME] = R.string.server_lab_masque_user_error
        }
        if (configType == EConfigType.TROJAN && form.streamSecurity.isBlank()) {
            errors[ServerField.STREAM_SECURITY] = R.string.server_lab_stream_security
        }
        if (configType == EConfigType.MASQUE && form.streamSecurity.isNotBlank() && form.streamSecurity != TLS) {
            errors[ServerField.STREAM_SECURITY] = R.string.server_lab_masque_tls_error
        }
        if (configType == EConfigType.WIREGUARD || configType == EConfigType.MASQUE) {
            if (!isIpList(form.remoteDNS)) {
                errors[ServerField.REMOTE_DNS] = R.string.server_lab_remote_dns
            }
        }
        if (configType == EConfigType.MASQUE &&
            form.masqueHeaders.isNotBlank() &&
            !isValidMasqueHeaders(form.masqueHeaders)
        ) {
            errors[ServerField.MASQUE_HEADERS] = R.string.server_lab_masque_headers_error
        }
        if (configType == EConfigType.MASQUE && !form.masqueWarpEnabled &&
            form.password.isNotBlank() &&
            hasMasqueAuthorization(form.masqueHeaders)
        ) {
            errors[ServerField.MASQUE_HEADERS] = R.string.server_lab_masque_auth_error
        }
        if (configType == EConfigType.MASQUE && form.masqueWarpEnabled) {
            if (form.masqueWarpPrivateKey.isBlank()) {
                errors[ServerField.MASQUE_WARP_PRIVATE_KEY] = R.string.server_lab_masque_warp_private_key
            }
            if (form.masqueWarpPublicKey.isBlank()) {
                errors[ServerField.MASQUE_WARP_PUBLIC_KEY] = R.string.server_lab_masque_warp_public_key
            }
            if (!isValidMasqueWarpAddresses(form.masqueWarpAddress)) {
                errors[ServerField.MASQUE_WARP_ADDRESS] = R.string.server_lab_masque_warp_address_error
            }
        }
        if (configType == EConfigType.MASQUE && !isValidMasqueHost(form.host)) {
            errors[ServerField.HOST] = R.string.server_lab_masque_host_error
        }
        if (configType == EConfigType.MASQUE && !isValidMasquePath(form.path)) {
            errors[ServerField.PATH] = R.string.server_lab_masque_path_error
        }
        if (MultiplexPolicy.supports(configType)) {
            val vision = configType == EConfigType.VLESS && form.flow.isNotBlank() &&
                form.network != NetworkType.XDRIVE.type
            if (form.multiplexMode !in setOf("default", "off", "custom") ||
                (form.network == NetworkType.XDRIVE.type && form.multiplexMode == "off")
            ) {
                errors[ServerField.MULTIPLEX_MODE] = R.string.server_mux_xdrive
            }
            if (form.multiplexMode == "custom") {
                // Vision pins the TCP pool off, so its hidden fields are neither read nor validated.
                if (!vision && (form.multiplexMaxInnerConns.toIntOrNull() ?: -1) !in
                    AppConfig.MUX_MAX_INNER_CONNS_RANGE
                ) {
                    errors[ServerField.MULTIPLEX_MAX_INNER_CONNS] = R.string.server_mux_max_inner_conns_error
                }
                if ((form.multiplexXudpMaxInnerConns.toIntOrNull() ?: -1) !in
                    AppConfig.MUX_MAX_INNER_CONNS_RANGE
                ) {
                    errors[ServerField.MULTIPLEX_XUDP_MAX_INNER_CONNS] =
                        R.string.server_mux_max_inner_conns_error
                }
                if (!vision && !isValidReuseTimes(form.multiplexMaxReuseTimes)) {
                    errors[ServerField.MULTIPLEX_MAX_REUSE_TIMES] = R.string.server_mux_max_reuse_times_error
                }
                if (!isValidReuseTimes(form.multiplexXudpMaxReuseTimes)) {
                    errors[ServerField.MULTIPLEX_XUDP_MAX_REUSE_TIMES] =
                        R.string.server_mux_max_reuse_times_error
                }
                if (form.multiplexUdp443 !in setOf("reject", "allow", "skip") ||
                    (form.network == NetworkType.XDRIVE.type && form.multiplexUdp443 == "skip")
                ) {
                    errors[ServerField.MULTIPLEX_UDP443] = R.string.server_mux_udp443_error
                }
            }
        }
        if (form.network == NetworkType.XDRIVE.type) {
            if (form.xdriveExtra.isNotBlank() && XdriveConfigValidator.parseExtra(form.xdriveExtra) == null) {
                errors[ServerField.XDRIVE_EXTRA] = R.string.server_lab_xdrive_extra_error
            }
            if (configType != EConfigType.VLESS) {
                errors[ServerField.NETWORK] = R.string.server_lab_xdrive_vless_error
            }
            if (form.streamSecurity == AppConfig.REALITY) {
                errors[ServerField.STREAM_SECURITY] = R.string.server_lab_xdrive_security_error
            }
            if (form.service !in XdriveConfigValidator.services) {
                errors[ServerField.SERVICE] = R.string.server_lab_xdrive_service_error
            }
            if (form.service != XDRIVE_SERVICE_TEMPLATE && form.endpoint.isBlank()) {
                errors[ServerField.ENDPOINT] = R.string.server_lab_xdrive_endpoint
            }
            if (configType == EConfigType.VLESS &&
                (form.encryption.isBlank() || form.encryption.equals("none", ignoreCase = true))
            ) {
                errors[ServerField.ENCRYPTION] = R.string.server_lab_xdrive_encryption_error
            }
            val usesSecrets = XdriveConfigValidator.usesSecrets(form.service)
            val secrets = if (usesSecrets) XdriveConfigValidator.parseSecrets(form.secrets) else null
            if (usesSecrets && secrets == null) {
                errors[ServerField.SECRETS] = R.string.server_lab_xdrive_secrets_format_error
            }
            when (form.service) {
                XDRIVE_SERVICE_GOOGLE_DRIVE -> {
                    if (secrets != null && !XdriveConfigValidator.isValidGoogleDriveSecrets(secrets)) {
                        errors[ServerField.SECRETS] = R.string.server_lab_xdrive_secrets_error
                    }
                }
                XDRIVE_SERVICE_S3 -> {
                    if (!XdriveConfigValidator.isValidS3Endpoint(form.endpoint)) {
                        errors[ServerField.ENDPOINT] = R.string.server_lab_xdrive_s3_endpoint_error
                    }
                    if (!XdriveConfigValidator.isValidS3(form.s3)) {
                        errors[ServerField.S3] = R.string.server_lab_xdrive_s3_error
                    }
                    if (secrets != null && !XdriveConfigValidator.isValidS3Secrets(secrets)) {
                        errors[ServerField.SECRETS] = R.string.server_lab_xdrive_s3_secrets_error
                    }
                }
                XDRIVE_SERVICE_DB -> {
                    val type = XdriveConfigValidator.dbType(form.endpoint)
                    if (type == null) {
                        errors[ServerField.ENDPOINT] = R.string.server_lab_xdrive_db_endpoint_error
                    } else {
                        if (secrets != null && !XdriveConfigValidator.isValidDbSecrets(type, secrets)) {
                            errors[ServerField.SECRETS] = R.string.server_lab_xdrive_db_secrets_error
                        }
                        if (!XdriveConfigValidator.isValidDb(type, form.db)) {
                            errors[ServerField.DB] = R.string.server_lab_xdrive_db_error
                        }
                    }
                }
                XDRIVE_SERVICE_TEMPLATE -> {
                    if (form.template.isBlank() || !XdriveConfigValidator.isValidTemplate(form.template)) {
                        errors[ServerField.TEMPLATE] = R.string.server_lab_xdrive_template
                    }
                }
            }
        }
        if (form.xhttpExtra.isNotBlank() && JsonUtil.parseString(form.xhttpExtra) == null) {
            errors[ServerField.XHTTP_EXTRA] = R.string.server_lab_xhttp_extra
        }
        if (form.finalMask.isNotBlank() && JsonUtil.parseString(form.finalMask) == null) {
            errors[ServerField.FINAL_MASK] = R.string.server_lab_final_mask
        } else if (form.network == NetworkType.XDRIVE.type &&
            !XdriveConfigValidator.isValidFinalMask(
                form.finalMask.nullIfBlank(),
                h3 = XdriveConfigValidator.usesH3(form.streamSecurity, form.alpn),
                googleDrive = form.service == XDRIVE_SERVICE_GOOGLE_DRIVE
            )
        ) {
            errors[ServerField.FINAL_MASK] = R.string.server_lab_xdrive_final_mask_error
        }
        if (form.network == NetworkType.XDRIVE.type && form.flow.isNotBlank()) {
            errors[ServerField.FLOW] = R.string.server_lab_xdrive_flow_error
        }
        return errors
    }

    private fun isIpList(value: String): Boolean {
        if (value.isBlank()) return true
        val entries = value.split(",").map(String::trim)
        if (entries.any(String::isEmpty)) return false
        return entries.all { entry -> Utils.isPureIpAddress(entry) && !entry.startsWith("[") }
    }

    private fun hasMasqueAuthorization(value: String?): Boolean {
        return hasMasqueHeader(value, "Authorization") { it.isNotBlank() }
    }

    private fun hasMasqueHeader(
        value: String?,
        expectedName: String,
        valuePredicate: (String) -> Boolean = { true },
    ): Boolean {
        val headers = masqueHeaderEntries(value.orEmpty()) ?: return false
        return headers.any { (name, headerValue) ->
            name.equals(expectedName, ignoreCase = true) && valuePredicate(headerValue)
        }
    }

    /** Blank keeps Xray's own 1024; 0 means the same, and negatives/overflow are rejected. */
    private fun isValidReuseTimes(value: String): Boolean =
        value.isBlank() || (value.toIntOrNull() ?: -1) in AppConfig.MUX_REUSE_TIMES_RANGE

    private fun isValidMasqueHeaders(value: String?): Boolean {
        return masqueHeaderEntries(value)?.all { (name, headerValue) ->
            isValidHeaderName(name) &&
                !name.equals("Host", ignoreCase = true) &&
                !name.equals("Capsule-Protocol", ignoreCase = true) &&
                isValidHeaderValue(headerValue)
        } == true
    }

    private fun masqueHeaderEntries(value: String?): List<Pair<String, String>>? {
        val raw = value.orEmpty().trim()
        if (raw.startsWith("{")) {
            val headers = JsonUtil.parseString(raw) ?: return null
            val entries = mutableListOf<Pair<String, String>>()
            for ((name, headerValue) in headers.entrySet()) {
                if (!headerValue.isJsonPrimitive || !headerValue.asJsonPrimitive.isString) {
                    return null
                }
                entries += name to headerValue.asString
            }
            return entries
        }
        val entries = mutableListOf<Pair<String, String>>()
        for (line in raw.lineSequence().filter(String::isNotBlank)) {
            val separator = line.indexOf(':')
            if (separator <= 0) return null
            entries += line.substring(0, separator).trim() to line.substring(separator + 1).trim()
        }
        return entries
    }

    private fun isValidMasqueHost(value: String): Boolean {
        if (value.isBlank()) return true
        return runCatching {
            val uri = URI("https://$value")
            uri.host != null &&
                uri.rawAuthority == value &&
                uri.rawPath.isNullOrEmpty() &&
                uri.rawQuery == null &&
                uri.rawFragment == null
        }.getOrDefault(false)
    }

    private fun isValidMasquePath(value: String): Boolean {
        if (value.isBlank()) return true
        return value.startsWith('/') &&
            value.replace("{target}", "")
                .replace("{ipproto}", "")
                .replace("{?target,ipproto}", "")
                .replace("{?ipproto,target}", "")
                .replace("{&target,ipproto}", "")
                .replace("{&ipproto,target}", "")
                .none { it == '{' || it == '}' } &&
            !value.contains('\r') &&
            !value.contains('\n')
    }

    private fun isValidMasqueWarpAddresses(value: String): Boolean {
        if (value.isBlank()) return false
        var hasIpv4 = false
        var hasIpv6 = false
        return value.split(",").map(String::trim).all { entry ->
            if (entry.isEmpty()) return@all false
            val separator = entry.indexOf('/')
            if (separator != entry.lastIndexOf('/')) return@all false
            val address = if (separator >= 0) entry.substring(0, separator) else entry
            if (address.startsWith("[") || !Utils.isPureIpAddress(address)) return@all false
            val isIpv4 = !address.contains(':')
            val prefix = if (separator >= 0) {
                entry.substring(separator + 1).toIntOrNull() ?: return@all false
            } else {
                null
            }
            val maxPrefix = if (isIpv4) 32 else 128
            if (prefix != null && prefix !in 0..maxPrefix) return@all false
            if (isIpv4) {
                if (hasIpv4) return@all false
                hasIpv4 = true
            } else {
                if (hasIpv6) return@all false
                hasIpv6 = true
            }
            true
        }
    }

    private fun isValidHeaderName(value: String): Boolean =
        HEADER_NAME_PATTERN.matches(value)

    private fun isValidHeaderValue(value: String): Boolean =
        value.all { it == '\t' || it.code in 0x20..0x7e || it.code >= 0x80 }

    private val HEADER_NAME_PATTERN = Regex("""^[!#$%&'*+.^_`|~0-9A-Za-z-]+$""")

}
