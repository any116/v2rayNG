package com.v2ray.ang.ui.server

import androidx.compose.runtime.Immutable
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.profile.ProfileMultiplexData
import com.v2ray.ang.dto.subscription.SubscriptionOption
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.ui.base.BaseAction
import com.v2ray.ang.ui.base.BaseEvent
import com.v2ray.ang.ui.base.BaseUiState

typealias ChainMember = com.v2ray.ang.dto.profile.ChainMemberData
typealias ServerForm = com.v2ray.ang.dto.profile.ServerFormData

@Immutable
data class ServerOptions(
    val subscriptions: List<SubscriptionOption> = emptyList(),
    val multiplexDefaultEnabled: Boolean = false,
    val multiplexDefaults: ProfileMultiplexData = ProfileMultiplexData(
        AppConfig.MUX_MAX_INNER_CONNS_DEFAULT,
        AppConfig.MUX_MAX_INNER_CONNS_DEFAULT
    )
)

enum class ServerField(
    val get: (ServerForm) -> String,
    val set: (ServerForm, String) -> ServerForm
) {
    REMARKS({ it.remarks }, { f, v -> f.copy(remarks = v) }),
    ADDRESS({ it.address }, { f, v -> f.copy(address = v) }),
    PORT({ it.port }, { f, v -> f.copy(port = v) }),
    PASSWORD({ it.password }, { f, v -> f.copy(password = v) }),
    METHOD({ it.method }, { f, v -> f.copy(method = v) }),
    FLOW({ it.flow }, { f, v -> f.copy(flow = v) }),
    MULTIPLEX_MODE({ it.multiplexMode }, { f, v -> f.copy(multiplexMode = v) }),
    MULTIPLEX_MAX_INNER_CONNS(
        { it.multiplexMaxInnerConns }, { f, v -> f.copy(multiplexMaxInnerConns = v) }
    ),
    MULTIPLEX_XUDP_MAX_INNER_CONNS(
        { it.multiplexXudpMaxInnerConns }, { f, v -> f.copy(multiplexXudpMaxInnerConns = v) }
    ),
    MULTIPLEX_MAX_REUSE_TIMES(
        { it.multiplexMaxReuseTimes }, { f, v -> f.copy(multiplexMaxReuseTimes = v) }
    ),
    MULTIPLEX_XUDP_MAX_REUSE_TIMES(
        { it.multiplexXudpMaxReuseTimes }, { f, v -> f.copy(multiplexXudpMaxReuseTimes = v) }
    ),
    MULTIPLEX_UDP443({ it.multiplexUdp443 }, { f, v -> f.copy(multiplexUdp443 = v) }),
    ENCRYPTION({ it.encryption }, { f, v -> f.copy(encryption = v) }),
    USERNAME({ it.username }, { f, v -> f.copy(username = v) }),
    SECRET_KEY({ it.secretKey }, { f, v -> f.copy(secretKey = v) }),
    PUBLIC_KEY({ it.publicKey }, { f, v -> f.copy(publicKey = v) }),
    PRE_SHARED_KEY({ it.preSharedKey }, { f, v -> f.copy(preSharedKey = v) }),
    RESERVED({ it.reserved }, { f, v -> f.copy(reserved = v) }),
    LOCAL_ADDRESS({ it.localAddress }, { f, v -> f.copy(localAddress = v) }),
    MTU({ it.mtu }, { f, v -> f.copy(mtu = v) }),
    REMOTE_DNS({ it.remoteDNS }, { f, v -> f.copy(remoteDNS = v) }),
    OBFS({ it.obfs }, { f, v -> f.copy(obfs = v) }),
    OBFS_PASSWORD({ it.obfsPassword }, { f, v -> f.copy(obfsPassword = v) }),
    MIN_PACKET_SIZE({ it.minPacketSize }, { f, v -> f.copy(minPacketSize = v) }),
    MAX_PACKET_SIZE({ it.maxPacketSize }, { f, v -> f.copy(maxPacketSize = v) }),
    PORT_HOPPING({ it.portHopping }, { f, v -> f.copy(portHopping = v) }),
    PORT_HOPPING_INTERVAL({ it.portHoppingInterval }, { f, v -> f.copy(portHoppingInterval = v) }),
    BANDWIDTH_DOWN({ it.bandwidthDown }, { f, v -> f.copy(bandwidthDown = v) }),
    BANDWIDTH_UP({ it.bandwidthUp }, { f, v -> f.copy(bandwidthUp = v) }),
    NETWORK({ it.network }, { f, v -> f.copy(network = v) }),
    HEADER_TYPE({ it.headerType }, { f, v -> f.copy(headerType = v) }),
    HOST({ it.host }, { f, v -> f.copy(host = v) }),
    PATH({ it.path }, { f, v -> f.copy(path = v) }),
    XHTTP_EXTRA({ it.xhttpExtra }, { f, v -> f.copy(xhttpExtra = v) }),
    MASQUE_HEADERS({ it.masqueHeaders }, { f, v -> f.copy(masqueHeaders = v) }),
    MASQUE_WARP_PRIVATE_KEY({ it.masqueWarpPrivateKey }, { f, v -> f.copy(masqueWarpPrivateKey = v) }),
    MASQUE_WARP_PUBLIC_KEY({ it.masqueWarpPublicKey }, { f, v -> f.copy(masqueWarpPublicKey = v) }),
    MASQUE_WARP_ADDRESS({ it.masqueWarpAddress }, { f, v -> f.copy(masqueWarpAddress = v) }),
    ENDPOINT({ it.endpoint }, { f, v -> f.copy(endpoint = v) }),
    SERVICE({ it.service }, { f, v -> f.copy(service = v) }),
    SECRETS({ it.secrets }, { f, v -> f.copy(secrets = v) }),
    TEMPLATE({ it.template }, { f, v -> f.copy(template = v) }),
    S3({ it.s3 }, { f, v -> f.copy(s3 = v) }),
    DB({ it.db }, { f, v -> f.copy(db = v) }),
    XDRIVE_EXTRA({ it.xdriveExtra }, { f, v -> f.copy(xdriveExtra = v) }),
    FINAL_MASK({ it.finalMask }, { f, v -> f.copy(finalMask = v) }),
    KCP_MTU({ it.kcpMtu }, { f, v -> f.copy(kcpMtu = v) }),
    KCP_TTI({ it.kcpTti }, { f, v -> f.copy(kcpTti = v) }),
    BROWSER_DIALER({ it.browserDialerMode }, { f, v -> f.copy(browserDialerMode = v) }),
    STREAM_SECURITY({ it.streamSecurity }, { f, v -> f.copy(streamSecurity = v) }),
    SNI({ it.sni }, { f, v -> f.copy(sni = v) }),
    FINGERPRINT({ it.fingerPrint }, { f, v -> f.copy(fingerPrint = v) }),
    ALPN({ it.alpn }, { f, v -> f.copy(alpn = v) }),
    PUBLIC_KEY_REALITY({ it.publicKeyReality }, { f, v -> f.copy(publicKeyReality = v) }),
    SHORT_ID({ it.shortId }, { f, v -> f.copy(shortId = v) }),
    SPIDER_X({ it.spiderX }, { f, v -> f.copy(spiderX = v) }),
    MLDSA65_VERIFY({ it.mldsa65Verify }, { f, v -> f.copy(mldsa65Verify = v) }),
    ECH_CONFIG_LIST({ it.echConfigList }, { f, v -> f.copy(echConfigList = v) }),
    VERIFY_PEER_CERT({ it.verifyPeerCertByName }, { f, v -> f.copy(verifyPeerCertByName = v) }),
    PINNED_CA256({ it.pinnedCA256 }, { f, v -> f.copy(pinnedCA256 = v) }),
    GROUP_TYPE({ it.groupType }, { f, v -> f.copy(groupType = v) }),
    GROUP_SUB_ID({ it.groupSubId }, { f, v -> f.copy(groupSubId = v) }),
    GROUP_FILTER({ it.groupFilter }, { f, v -> f.copy(groupFilter = v) }),
    GROUP_FALLBACK_TAG({ it.groupFallbackTag }, { f, v -> f.copy(groupFallbackTag = v) }),
    MODE({ it.mode }, { f, v -> f.copy(mode = v) }),
    XHTTP_MODE({ it.xhttpMode }, { f, v -> f.copy(xhttpMode = v) }),
    SERVICE_NAME({ it.serviceName }, { f, v -> f.copy(serviceName = v) }),
    AUTHORITY({ it.authority }, { f, v -> f.copy(authority = v) }),
    SEED({ it.seed }, { f, v -> f.copy(seed = v) });
}

@Immutable
data class ServerEditorSnapshot(val form: ServerForm, val rawContent: String)

/** A validation result belongs to the submitted value, not to subsequent edits in the buffer. */
@Immutable
data class ServerFieldError(val message: Int, val submittedValue: String)

internal fun ServerForm.validationErrors(errors: Map<ServerField, Int>): Map<ServerField, ServerFieldError> =
    errors.mapValues { (field, message) -> ServerFieldError(message, field.get(this)) }

@Immutable
@ConsistentCopyVisibility
data class ServerCertificateInputs internal constructor(
    private val fieldValues: Map<ServerField, String>,
    private val masqueWarpEnabled: Boolean
) {
    internal fun matches(text: (ServerField) -> String, masqueWarpEnabled: Boolean): Boolean =
        this.masqueWarpEnabled == masqueWarpEnabled && fieldValues.all { (field, value) -> text(field) == value }

    companion object {
        private val fields = listOf(
            ServerField.ADDRESS,
            ServerField.PORT,
            ServerField.PORT_HOPPING,
            ServerField.NETWORK,
            ServerField.HEADER_TYPE,
            ServerField.HOST,
            ServerField.AUTHORITY,
            ServerField.STREAM_SECURITY,
            ServerField.SNI,
            ServerField.ALPN,
            ServerField.ECH_CONFIG_LIST,
            ServerField.VERIFY_PEER_CERT,
            ServerField.PINNED_CA256
        )

        internal fun from(form: ServerForm): ServerCertificateInputs =
            ServerCertificateInputs(fields.associateWith { it.get(form) }, form.masqueWarpEnabled)
    }
}

sealed interface ServerEvent : BaseEvent.Platform {
    data object ConfirmDeleteProfile : ServerEvent
    data class CertificateFetched(val pinnedCA256: String, val inputs: ServerCertificateInputs) : ServerEvent
}

@Immutable
data class ServerHeader(
    val configType: EConfigType = EConfigType.VMESS,
    val canDelete: Boolean = false,
    val isLoaded: Boolean = false
)

@Immutable
data class ServerUiState(
    val configType: EConfigType = EConfigType.VMESS,
    val guid: String = "",
    val isRunning: Boolean = false,
    val isSelected: Boolean = false,
    val initialForm: ServerForm? = null,
    val isLoaded: Boolean = false,
    val options: ServerOptions = ServerOptions(),
    val initialRawContent: String = "",
    val isFetchingCert: Boolean = false,
    val fieldErrors: Map<ServerField, ServerFieldError> = emptyMap()
) : BaseUiState {

    val isEdit: Boolean get() = guid.isNotEmpty()

    val canDelete: Boolean get() = isLoaded && isEdit && !isSelected

    val header: ServerHeader
        get() = ServerHeader(configType, canDelete, isLoaded)
}

sealed interface ServerAction : BaseAction {
    data class Save(val form: ServerForm, val rawContent: String) : ServerAction
    data object Back : ServerAction
    data object DeleteClicked : ServerAction
    data object ConfirmDeleteProfile : ServerAction
    data class FetchCertificate(val form: ServerForm) : ServerAction
    data object CertificateApplied : ServerAction
}
