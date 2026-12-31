package com.v2ray.ang.data.entities

import com.v2ray.ang.AppConfig
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.util.Utils
import kotlin.jvm.Transient

/**
 * Complete profile domain model.
 *
 * This is deliberately no longer a Room entity. List metadata and the complete protocol
 * payload have different invalidation and evolution requirements, so persistence is handled by
 * [ProfileMetadataItem] and [ProfilePayloadItem] at the DAO boundary.
 */
data class ProfileItem(
    val guid: String = "",

    /** Sparse ordering within a group; drag/insert rewrites a single row. */
    var sortOrder: Long = 0L,

    /**
     * Copy of the owning subscription's sortOrder, kept in sync by GROUP_ORDER_TRIGGERS.
     * Long.MAX_VALUE is the orphan fallback.
     */
    var groupSortOrder: Long = Long.MAX_VALUE,

    /**
     * Stable digest of duplicateIdentity() used by SQL dedupe. Empty means "not computed yet";
     * ProfileDao.backfillDedupeKeys fills it lazily. Never set this by hand.
     */
    var dedupeKey: String = "",

    val configVersion: Int = 4,
    val configType: EConfigType,
    var subscriptionId: String = "",
    var addedTime: Long = System.currentTimeMillis(),

    var remarks: String = "",
    var description: String? = null,
    var server: String? = null,
    var serverPort: String? = null,

    var password: String? = null,
    var method: String? = null,
    var flow: String? = null,
    /** Native per-node Multiplex; null keeps the existing app default behavior. */
    var multiplex: ProfileMultiplex? = null,
    var username: String? = null,

    var network: String? = null,
    var headerType: String? = null,
    var host: String? = null,
    var path: String? = null,
    var seed: String? = null,
    var kcpMtu: Int? = null,
    var kcpTti: Int? = null,

    var quicSecurity: String? = null,
    var quicKey: String? = null,
    var mode: String? = null,
    var serviceName: String? = null,
    var authority: String? = null,
    var xhttpMode: String? = null,
    var xhttpExtra: String? = null,
    var masqueHeaders: String? = null,
    var masqueWarp: Boolean = false,
    var masqueWarpPrivateKey: String? = null,
    var masqueWarpPublicKey: String? = null,
    var masqueWarpAddress: String? = null,
    var endpoint: String? = null,
    var service: String? = null,
    var secrets: String? = null,
    var template: String? = null,
    var s3: String? = null,
    var db: String? = null,
    var xdriveExtra: String? = null,
    var finalMask: String? = null,

    var security: String? = null,
    var sni: String? = null,
    var alpn: String? = null,
    var fingerPrint: String? = null,
    var insecure: Boolean? = null,
    var echConfigList: String? = null,
    var verifyPeerCertByName: String? = null,
    var pinnedCA256: String? = null,

    var publicKey: String? = null,
    var shortId: String? = null,
    var spiderX: String? = null,
    var mldsa65Verify: String? = null,

    var secretKey: String? = null,
    var preSharedKey: String? = null,
    var localAddress: String? = null,
    var reserved: String? = null,
    var mtu: Int? = null,

    var obfs: String? = null,
    var obfsPassword: String? = null,
    var minPacketSize: Int? = null,
    var maxPacketSize: Int? = null,
    var portHopping: String? = null,
    var portHoppingInterval: String? = null,
    @Deprecated("Use pinnedCA256")
    var pinSHA256: String? = null,
    var bandwidthDown: String? = null,
    var bandwidthUp: String? = null,

    var policyGroupType: String? = null,
    var policyGroupSubscriptionId: String? = null,
    var policyGroupFilter: String? = null,
    var policyGroupTestOutbounds: Boolean? = null,
    var policyGroupFallbackTag: String? = null,
    var proxyChainProfiles: String? = null,

    var browserDialerMode: String? = null,

    /** WireGuard DNS servers used inside the tunnel; entries must be plain IP addresses. */
    var remoteDNS: String? = null,

    /** Original numeric protocol id when this client does not know the enum yet. */
    @Transient
    val persistedConfigType: Int? = null,
) {

    companion object {
        const val SORT_STEP = 1024L

        fun create(configType: EConfigType): ProfileItem =
            ProfileItem(guid = Utils.getUuid(), configType = configType)
    }

    fun getServerAddressAndPort(): String {
        if (server.isNullOrEmpty() && configType == EConfigType.CUSTOM) {
            return "${AppConfig.LOOPBACK}:${AppConfig.PORT_SOCKS}"
        }
        return "${Utils.getIpv6Address(server)}:$serverPort"
    }

    /**
     * Identity for "remove duplicate configurations": everything that does not affect the
     * connection is zeroed. guid, sortOrder, groupSortOrder and dedupeKey MUST be cleared here
     * or two rows can never compare equal. ProfileDaoTest covers each of them.
     */
    fun duplicateIdentity(): ProfileItem =
        copy(
            guid = "",
            sortOrder = 0L,
            groupSortOrder = Long.MAX_VALUE,
            dedupeKey = "",
            configVersion = 0,
            subscriptionId = "",
            addedTime = 0L,
            remarks = "",
            description = null
        )
}
