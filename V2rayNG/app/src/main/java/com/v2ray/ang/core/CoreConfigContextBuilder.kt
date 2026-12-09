package com.v2ray.ang.core

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.dao.ProfileDao
import com.v2ray.ang.data.dao.RoutingDao
import com.v2ray.ang.data.dao.SubscriptionDao
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.RulesetItem
import com.v2ray.ang.di.PlatformDependencies
import com.v2ray.ang.dto.CoreConfigContext
import com.v2ray.ang.enums.CoreResolvedType
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.isComplexType
import com.v2ray.ang.extension.isNotNullEmpty
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils

/**
 * Builds the runtime context for the selected profile, resolving the primary outbound and every
 * routing target up front. All reads are suspend: the caller runs inside the core startup
 * sequence, never on the main thread.
 */
object CoreConfigContextBuilder {

    private val complexTypeValues: List<Int>
        get() = EConfigType.entries.filter { it.isComplexType() }.map { it.value }

    /**
     * Resolves a session's profile and dependencies once. Returns null when the primary profile
     * cannot be loaded or resolved; network reloads must reuse the returned plan instead.
     */
    suspend fun build(context: Context, guid: String): CoreConfigContext? = build(
        context,
        guid,
        PlatformDependencies.profileDao(context),
        PlatformDependencies.subscriptionDao(context),
        PlatformDependencies.routingDao(context)
    )

    internal suspend fun build(
        context: Context,
        guid: String,
        profileDao: ProfileDao,
        subscriptionDao: SubscriptionDao,
        routingDao: RoutingDao
    ): CoreConfigContext? {
        val config = profileDao.findByGuid(guid) ?: return null

        // Keep the raw document too: a subscription refresh can remove this guid before a handover.
        if (config.configType == EConfigType.CUSTOM) {
            return CoreConfigContext(
                context = context,
                guid = guid,
                selectedProfile = config,
                isCustom = true,
                rawConfig = profileDao.raw(guid)
            )
        }

        val scope = ConfigScope(profileDao, subscriptionDao, routingDao)
        // Loaded once, consumed by both the routing-outbound resolver and the DTO.
        val routingRulesets = scope.routingDao.all()

        val primaryResolvedOutbound = resolveOutbound(scope, AppConfig.TAG_PROXY, config)
            ?: run {
                LogUtil.e(AppConfig.TAG, "Failed to resolve main outbound for '${config.remarks}'")
                return null
            }
        val routingResolvedOutbounds = resolveRoutingOutbounds(scope, routingRulesets)
        val resolvedOutbounds = listOf(primaryResolvedOutbound) + routingResolvedOutbounds
        val routingDomainRules = collectRoutingDomainRulesForDns(routingRulesets)

        return CoreConfigContext(
            context = context,
            guid = guid,
            selectedProfile = config,
            resolvedOutbounds = resolvedOutbounds,
            routingDomainRules = routingDomainRules,
            routingRulesets = routingRulesets,
        )
    }

    /** Per-build handle on the DAOs, so the private resolvers stay free of Context plumbing. */
    private class ConfigScope(
        val profileDao: ProfileDao,
        val subscriptionDao: SubscriptionDao,
        val routingDao: RoutingDao
    ) {
        val complexTypes: List<Int> = complexTypeValues

        suspend fun profileByRemarks(remarks: String?): ProfileItem? =
            remarks?.takeIf { it.isNotEmpty() }?.let { profileDao.findByRemarks(it) }
    }

    /**
     * Resolves one outbound target. CUSTOM yields no entry.
     */
    private suspend fun resolveOutbound(
        scope: ConfigScope,
        tag: String,
        config: ProfileItem,
    ): CoreConfigContext.ResolvedOutbound? {
        if (config.configType == EConfigType.CUSTOM) return null

        val (resolvedProfiles, resolvedType) = when (config.configType) {
            EConfigType.POLICYGROUP -> Pair(
                resolvePolicyGroupProfiles(config, scope),
                CoreResolvedType.POLICYGROUP,
            )

            EConfigType.PROXYCHAIN -> {
                val chain = resolveProxyChainProfiles(config, scope)
                Pair(chain, if (chain.size <= 1) CoreResolvedType.NORMAL else CoreResolvedType.PROXYCHAIN)
            }

            else -> {
                val chain = resolveProxyChainProfilesFromGroup(config, scope)
                Pair(chain, if (chain.size <= 1) CoreResolvedType.NORMAL else CoreResolvedType.PROXYCHAIN)
            }
        }

        val rawConfig = if (config.configType == EConfigType.CUSTOM_OUTBOUND) {
            scope.profileDao.raw(config.guid)
        } else {
            null
        }
        return CoreConfigContext.ResolvedOutbound(
            tag = tag,
            profile = config,
            resolvedProfiles = resolvedProfiles,
            resolvedType = resolvedType,
            rawConfig = rawConfig,
        )
    }

    /**
     * Non-builtin routing targets from enabled rules. Missing or unusable targets are skipped and
     * handled by the fallback logic.
     */
    private suspend fun resolveRoutingOutbounds(
        scope: ConfigScope,
        rulesetItems: List<RulesetItem>,
    ): List<CoreConfigContext.ResolvedOutbound> {
        val resolvedOutbounds = mutableListOf<CoreConfigContext.ResolvedOutbound>()
        val processedTags = mutableSetOf<String>()

        val candidateTags = rulesetItems
            .filter { it.enabled }
            .mapNotNull { it.outboundTag.takeIf { tag -> tag.isNotBlank() } }
            .filter { tag -> tag !in AppConfig.BUILTIN_OUTBOUND_TAGS }
            .distinct()

        for (tag in candidateTags) {
            if (!processedTags.add(tag)) continue
            try {
                val profile = scope.profileByRemarks(tag) ?: run {
                    LogUtil.w(AppConfig.TAG, "Routing tag '$tag' has no matching profile — falling back to proxy at routing time")
                    continue
                }
                val resolvedOutbound = resolveOutbound(scope, tag, profile) ?: run {
                    LogUtil.w(AppConfig.TAG, "Cannot use CUSTOM profile as routing outbound for tag '$tag', skipping")
                    continue
                }
                if (resolvedOutbound.resolvedProfiles.isEmpty()) {
                    LogUtil.w(AppConfig.TAG, "Routing outbound '$tag' resolved to empty list, skipping")
                    continue
                }
                resolvedOutbounds.add(resolvedOutbound)
                LogUtil.d(
                    AppConfig.TAG,
                    "Resolved routing outbound: tag='$tag', type='${resolvedOutbound.resolvedType}', profiles=${resolvedOutbound.resolvedProfiles.size}"
                )
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to resolve routing outbound for tag '$tag', skipping", e)
            }
        }

        return resolvedOutbounds
    }

    private suspend fun resolvePolicyGroupProfiles(config: ProfileItem, scope: ConfigScope): List<ProfileItem> {
        return try {
            // Must pass the policy group's TARGET subscription (policyGroupSubscriptionId),
            // not config.subscriptionId which is where the group node itself lives.
            val targetSubId = config.policyGroupSubscriptionId.orEmpty()
            val filter = config.policyGroupFilter
            scope.profileDao.profilesOfScope(targetSubId, scope.complexTypes)
                .asSequence()
                .filter { it.server.isNotNullEmpty() }
                .filter { Utils.isPureIpAddress(it.server!!) || Utils.isValidUrl(it.server!!) }
                .filter { profile ->
                    if (filter.isNullOrBlank()) {
                        true
                    } else {
                        try {
                            Regex(filter).containsMatchIn(profile.remarks)
                        } catch (_: Exception) {
                            profile.remarks.contains(filter)
                        }
                    }
                }
                .toList()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to resolve policy group profiles for '${config.remarks}'", e)
            listOf(config)
        }
    }

    /**
     * Chain nodes listed explicitly on the profile, in the stored order, reversed so the first
     * hop ends up last.
     */
    private suspend fun resolveProxyChainProfiles(config: ProfileItem, scope: ConfigScope): List<ProfileItem> {
        val chain = config.proxyChainProfiles
        if (chain.isNullOrBlank()) return listOf(config)

        return try {
            val resolved = mutableListOf<ProfileItem>()
            for (remark in chain.split(",")) {
                val profile = scope.profileByRemarks(remark) ?: continue
                if (!profile.server.isNotNullEmpty()) continue
                if (!(Utils.isPureIpAddress(profile.server!!) || Utils.isValidUrl(profile.server!!))) continue
                if (profile.configType.isComplexType()) continue
                resolved.add(profile)
            }
            resolved.reversed()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to resolve proxy chain profiles for '${config.remarks}'", e)
            listOf(config)
        }
    }

    /**
     * Chain nodes taken from the subscription neighbours, in order: next, current, prev.
     */
    private suspend fun resolveProxyChainProfilesFromGroup(config: ProfileItem, scope: ConfigScope): List<ProfileItem> {
        if (config.subscriptionId.isEmpty()) return listOf(config)

        return try {
            val subItem = scope.subscriptionDao.find(config.subscriptionId) ?: return listOf(config)
            val resolved = mutableListOf<ProfileItem>()
            val seen = mutableSetOf(config.guid)

            fun addHop(remarks: String?, role: String, hop: ProfileItem?) {
                if (remarks.isNullOrBlank()) return
                if (hop == null) {
                    LogUtil.w(AppConfig.TAG, "Subscription $role proxy '$remarks' has no matching profile, skipping")
                    return
                }
                if (hop.configType.isComplexType()) {
                    LogUtil.w(AppConfig.TAG, "Subscription $role proxy '$remarks' is a complex type, skipping")
                    return
                }
                if (!seen.add(hop.guid)) {
                    LogUtil.w(AppConfig.TAG, "Subscription $role proxy '$remarks' duplicates a hop, skipping")
                    return
                }
                resolved.add(hop)
            }

            addHop(subItem.nextProfile, "exit", scope.profileByRemarks(subItem.nextProfile))
            resolved.add(config)
            addHop(subItem.prevProfile, "entry", scope.profileByRemarks(subItem.prevProfile))
            resolved
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to resolve proxy chain from group for '${config.remarks}'", e)
            listOf(config)
        }
    }

    /**
     * Enabled domain rules in original order, outbound normalized to proxy / direct / block.
     */
    private fun collectRoutingDomainRulesForDns(
        rulesetItems: List<RulesetItem>,
    ): List<CoreConfigContext.RoutingDomainRule> {
        val result = mutableListOf<CoreConfigContext.RoutingDomainRule>()
        rulesetItems
            .filter { it.enabled }
            .filter { !it.domain.isNullOrEmpty() }
            .forEach { rule ->
                result.add(
                    CoreConfigContext.RoutingDomainRule(
                        domain = rule.domain.orEmpty(),
                        outboundTag = when (rule.outboundTag) {
                            AppConfig.TAG_DIRECT -> AppConfig.TAG_DIRECT
                            AppConfig.TAG_BLOCKED -> AppConfig.TAG_BLOCKED
                            else -> AppConfig.TAG_PROXY
                        }
                    )
                )
            }
        return result
    }

}
