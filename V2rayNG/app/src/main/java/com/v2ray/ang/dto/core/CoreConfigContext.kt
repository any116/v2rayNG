package com.v2ray.ang.dto.core

import android.content.Context
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.RulesetItem
import com.v2ray.ang.enums.core.CoreResolvedType

/**
 * Session-owned configuration inputs. Network handovers rebuild from this plan, not from live
 * profile/route rows that subscription updates may replace or delete while the core is running.
 * Builders must not mutate the profiles or lists retained here.
 */
data class CoreConfigContext(
    val context: Context,
    val guid: String,
    val selectedProfile: ProfileItem,
    val isCustom: Boolean = false,
    val rawConfig: String? = null,
    val resolvedOutbounds: List<ResolvedOutbound> = emptyList(),
    val routingDomainRules: List<RoutingDomainRule> = emptyList(),
    val routingRulesets: List<RulesetItem> = emptyList()
) {
    data class ResolvedOutbound(
        val tag: String,
        val profile: ProfileItem,
        val resolvedProfiles: List<ProfileItem>,
        val resolvedType: CoreResolvedType,
        val rawConfig: String? = null
    )

    data class RoutingDomainRule(
        val domain: List<String>,
        val outboundTag: String
    )
}
