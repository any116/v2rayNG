package com.v2ray.ang.data.repository

import android.app.Application
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.insertHeaderItem
import androidx.paging.map
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.data.dao.ProfileDao
import com.v2ray.ang.data.dao.SubscriptionDao
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.DropdownOption
import com.v2ray.ang.dto.profile.ProfileMultiplexData
import com.v2ray.ang.dto.profile.ServerEditData
import com.v2ray.ang.dto.profile.ServerFormData
import com.v2ray.ang.dto.subscription.SubscriptionOption
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.extension.text.normalizeLike
import com.v2ray.ang.fmt.CustomFmt
import com.v2ray.ang.fmt.CustomOutboundFmt
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.CertificateFingerprintManager
import com.v2ray.ang.util.MultiplexPolicy
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

open class ServerRepository @Inject constructor(
    private val app: Application,
    private val profileDao: ProfileDao,
    private val subscriptionDao: SubscriptionDao,
    private val settings: SettingsStore,
    @IoDispatcher io: CoroutineDispatcher
) : BaseRepository(io) {

    // ---- Read ----

    open suspend fun loadEdit(guid: String, fallbackType: EConfigType): ServerEditData = withIO {
        val stored = if (guid.isEmpty()) null else profileDao.findByGuid(guid)
        if (guid.isNotEmpty() && stored == null) return@withIO ServerEditData(profile = null, configType = fallbackType)

        val configType = stored?.configType ?: fallbackType
        val isSelected = guid.isNotEmpty() && guid == profileDao.selectedGuid()

        val data = when (configType) {
            EConfigType.CUSTOM, EConfigType.CUSTOM_OUTBOUND -> ServerEditData(
                profile = stored?.toServerFormData(),
                configType = configType,
                isSelected = isSelected,
                rawContent = if (guid.isEmpty()) "" else profileDao.raw(guid).orEmpty(),
            )

            EConfigType.POLICYGROUP -> ServerEditData(
                profile = stored?.toServerFormData(),
                configType = configType,
                isSelected = isSelected,
                subscriptions = buildSubscriptions(),
            )

            else -> ServerEditData(profile = stored?.toServerFormData(), configType = configType, isSelected = isSelected)
        }
        return@withIO data.copy(
            multiplexDefaultEnabled = settings.bool(AppConfig.PREF_MUX_ENABLED, false),
            multiplexDefaults = ProfileMultiplexData(
                maxInnerConns = MultiplexPolicy.maxInnerConns(
                    settings.string(AppConfig.PREF_MUX_MAX_INNER_CONNS)
                ),
                xudpMaxInnerConns = MultiplexPolicy.maxInnerConns(
                    settings.string(AppConfig.PREF_MUX_XUDP_MAX_INNER_CONNS)
                ),
                xudpProxyUDP443 = settings.string(AppConfig.PREF_MUX_XUDP_PROXY_UDP443, "reject") ?: "reject",
                maxReuseTimes = MultiplexPolicy.reuseTimes(
                    settings.string(AppConfig.PREF_MUX_MAX_REUSE_TIMES)
                ),
                xudpMaxReuseTimes = MultiplexPolicy.reuseTimes(
                    settings.string(AppConfig.PREF_MUX_XUDP_MAX_REUSE_TIMES)
                )
            )
        )
    }

    open suspend fun isSelectedServer(guid: String): Boolean = withIO {
        guid.isNotEmpty() && guid == profileDao.selectedGuid()
    }

    open suspend fun findProfileByRemarks(remarks: String): ProfileItem? = withIO {
        profileDao.findByRemarks(remarks)
    }

    open suspend fun invalidProxyChainMembers(remarks: List<String>): List<String> = withIO {
        remarks.filter { name ->
            val profile = profileDao.findByRemarks(name)
            profile == null || profile.configType.isComplex
        }
    }

    open suspend fun saveStandardProfile(
        guid: String,
        subscriptionId: String,
        configType: EConfigType,
        form: ServerFormData
    ): String = withIO {
        val profile = form.toProfileItem(loadOrCreate(guid, configType), configType)
        if (configType == EConfigType.HYSTERIA2 && profile.security.isNullOrBlank()) {
            profile.security = AppConfig.TLS
        }
        profile.description = AngConfigManager.generateDescription(profile)
        applySubscriptionId(profile, subscriptionId)
        persistProfile(guid, profile)
    }

    open suspend fun saveCustomProfile(
        guid: String,
        subscriptionId: String,
        configType: EConfigType,
        remarks: String,
        content: String
    ): String = withIO {
        val (parsed, contentToSave) = if (configType == EConfigType.CUSTOM_OUTBOUND) {
            CustomOutboundFmt.parse(content)
        } else {
            CustomFmt.parse(content) to content
        }
        val profile = loadOrCreate(guid, configType).copy(
            remarks = remarks,
            server = parsed.server,
            serverPort = parsed.serverPort
        )
        profile.description = AngConfigManager.generateDescription(profile)
        applySubscriptionId(profile, subscriptionId)
        persistProfile(guid, profile, contentToSave)
    }

    open suspend fun savePolicyGroupProfile(
        guid: String,
        subscriptionId: String,
        remarks: String,
        typeIndex: Int,
        groupSubscriptionId: String,
        filter: String,
        testOutbounds: Boolean,
        fallbackTag: String
    ): String = withIO {
        val profile = loadOrCreate(guid, EConfigType.POLICYGROUP).copy(
            remarks = remarks.trim(),
            policyGroupFilter = filter.trim(),
            policyGroupType = typeIndex.toString(),
            policyGroupSubscriptionId = groupSubscriptionId,
            policyGroupTestOutbounds = testOutbounds,
            policyGroupFallbackTag = fallbackTag.trim().takeIf(String::isNotEmpty)
        )
        profile.description = buildPolicyGroupDescription(typeIndex, groupSubscriptionId, profile.policyGroupFilter.orEmpty())
        applySubscriptionId(profile, subscriptionId)
        persistProfile(guid, profile)
    }

    open suspend fun saveProxyChainProfile(
        guid: String,
        subscriptionId: String,
        remarks: String,
        members: List<String>
    ): String = withIO {
        val normalized = members.map(String::trim)
        val profile = loadOrCreate(guid, EConfigType.PROXYCHAIN).copy(
            remarks = remarks.trim(),
            proxyChainProfiles = normalized.joinToString(","),
            description = normalized.joinToString(" -> ")
        )
        applySubscriptionId(profile, subscriptionId)
        persistProfile(guid, profile)
    }

    open suspend fun fetchCertSha256(
        guid: String,
        configType: EConfigType,
        form: ServerFormData
    ): String? = withIO {
        val profile = form.toProfileItem(loadOrCreate(guid, configType), configType)
        CertificateFingerprintManager.fetchForManualFill(profile)
    }

    private suspend fun loadOrCreate(guid: String, configType: EConfigType): ProfileItem =
        if (guid.isEmpty()) ProfileItem.create(configType) else requireNotNull(profileDao.findByGuid(guid))

    private fun applySubscriptionId(profile: ProfileItem, subscriptionId: String) {
        if (profile.subscriptionId.isEmpty() && subscriptionId.isNotEmpty()) {
            profile.subscriptionId = subscriptionId
        }
    }

    private suspend fun persistProfile(guid: String, profile: ProfileItem, rawContent: String? = null): String {
        val targetGuid = guid.ifEmpty { profile.guid.ifEmpty { Utils.getUuid() } }
        profileDao.saveManualProfile(profile.copy(guid = targetGuid), rawContent, subscriptionDao, guid.isNotEmpty())
        settings.refreshSelection()
        return targetGuid
    }

    // ---- Paged dropdown sources ----

    /** Replaces buildChainCandidates(): List<String>. */
    open fun chainCandidatePager(query: String): Flow<PagingData<DropdownOption>> {
        val escapedQuery = query.trim().normalizeLike()
        return Pager(
            config = pagingConfig(),
            pagingSourceFactory = { profileDao.pageRemarks(EConfigType.complexTypeValues, escapedQuery) }
        ).flow.map { data ->
            data.map { DropdownOption(it.remarks, DropdownOption.Source.PROFILE) }
        }
    }

    /** Replaces buildFallbackTags(): List<String>. Builtin tags are not stored, so they go in as headers. */
    open fun fallbackTagPager(query: String): Flow<PagingData<DropdownOption>> {
        val trimmedQuery = query.trim()
        val escapedQuery = trimmedQuery.normalizeLike()
        val builtinTags = AppConfig.BUILTIN_OUTBOUND_TAGS
            .filter { tag ->
                tag != AppConfig.TAG_PROXY &&
                    (trimmedQuery.isEmpty() || tag.contains(trimmedQuery, ignoreCase = true))
            }
            .asReversed()
        return Pager(
            config = pagingConfig(),
            pagingSourceFactory = { profileDao.pageRemarks(FALLBACK_EXCLUDED, escapedQuery) }
        ).flow.map { data ->
            val profiles = data.map { DropdownOption(it.remarks, DropdownOption.Source.PROFILE) }
            builtinTags.fold(profiles) { paging, tag ->
                paging.insertHeaderItem(item = DropdownOption(tag, DropdownOption.Source.BUILTIN))
            }
        }
    }

    // ---- Write ----

    /**
     * Persists the server configuration. New rows go to the head of their group, the
     * selection is claimed when nothing is selected yet, and dedupeKey is invalidated so the
     * lazy backfill recomputes it.
     */
    open suspend fun saveProfile(guid: String, profile: ProfileItem, rawContent: String? = null): String = withIO {
        val targetGuid = guid.ifEmpty { profile.guid.ifEmpty { Utils.getUuid() } }
        profileDao.saveManualProfile(profile.copy(guid = targetGuid), rawContent, subscriptionDao, guid.isNotEmpty())
        settings.refreshSelection()
        targetGuid
    }

    open suspend fun removeProfile(guid: String) = withIO {
        profileDao.deleteProfiles(listOf(guid))
        settings.refreshSelection()
    }

    // ---- Derived text ----

    open suspend fun generateDescription(profile: ProfileItem): String = withIO {
        AngConfigManager.generateDescription(profile)
    }

    open suspend fun parseCustomConfig(content: String): ProfileItem = withIO {
        CustomFmt.parse(content)
    }

    open suspend fun parseCustomOutbound(content: String): Pair<ProfileItem, String> = withIO {
        CustomOutboundFmt.parse(content)
    }

    open suspend fun fetchCertSha256(profile: ProfileItem): String? = withIO {
        CertificateFingerprintManager.fetchForManualFill(profile)
    }

    open suspend fun buildPolicyGroupDescription(
        typeIndex: Int,
        subId: String,
        filter: String,
    ): String = withIO {
        val typeName = app.resources.getStringArray(R.array.policy_group_type).getOrNull(typeIndex).orEmpty()
        val subName = if (subId.isEmpty()) {
            app.getString(R.string.filter_config_all)
        } else {
            subscriptionDao.find(subId)?.remarks?.ifBlank { subId } ?: subId
        }
        "$typeName - $subName - $filter"
    }

    // ---- Internals ----

    private suspend fun buildSubscriptions(): List<SubscriptionOption> = buildList {
        add(SubscriptionOption(id = "", name = ""))
        subscriptionDao.all().forEach { sub ->
            add(SubscriptionOption(id = sub.guid, name = sub.remarks.ifBlank { sub.guid }))
        }
    }

    private companion object {
        val FALLBACK_EXCLUDED: List<Int> =
            listOf(EConfigType.CUSTOM, EConfigType.POLICYGROUP).map { it.value }

        const val PAGE_SIZE = 40
        const val INITIAL_LOAD_SIZE = 80
        const val PREFETCH_DISTANCE = 20

        fun pagingConfig() = PagingConfig(
            pageSize = PAGE_SIZE,
            initialLoadSize = INITIAL_LOAD_SIZE,
            prefetchDistance = PREFETCH_DISTANCE,
            enablePlaceholders = false,
        )
    }
}
