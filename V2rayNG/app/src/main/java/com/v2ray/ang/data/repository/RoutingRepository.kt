package com.v2ray.ang.data.repository

import android.app.Application
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.filter
import androidx.paging.insertHeaderItem
import androidx.paging.map
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.dao.ProfileDao
import com.v2ray.ang.data.dao.RoutingDao
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.RulesetItem
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.DropdownOption
import com.v2ray.ang.dto.network.UrlContentRequest
import com.v2ray.ang.dto.routing.RoutingEditData
import com.v2ray.ang.dto.routing.RoutingRuleData
import com.v2ray.ang.dto.routing.toRoutingRuleData
import com.v2ray.ang.dto.routing.toRulesetItem
import com.v2ray.ang.dto.routing.RoutingRuleRow
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.routing.RoutingType
import com.v2ray.ang.extension.text.normalizeLike
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID
import javax.inject.Inject

open class RoutingRepository @Inject constructor(
    private val app: Application,
    private val profileDao: ProfileDao,
    private val routingDao: RoutingDao,
    private val settings: SettingsStore,
    @IoDispatcher io: CoroutineDispatcher
) : BaseRepository(io) {

    // ----- Rule loading with id deduplication -----

    open suspend fun loadRuleRows(): List<RoutingRuleRow> = withIO {
        routingDao.repairedRules().map { item ->
            RoutingRuleRow(
                id = item.id,
                remarks = item.remarks.orEmpty(),
                detail = listOfNotNull(item.domain, item.ip, item.process)
                    .firstOrNull { it.isNotEmpty() }
                    ?.joinToString(", ")
                    ?: item.port.orEmpty(),
                outboundTag = item.outboundTag,
                locked = item.locked == true,
                enabled = item.enabled == true
            )
        }
    }

    /**
     * One IO pass for the whole edit screen so the ViewModel can publish a single state.
     *
     * Throws on storage failure - the caller must distinguish "not found" from "cannot read".
     */
    open suspend fun loadEditData(ruleId: String): RoutingEditData = withIO {
        RoutingEditData(
            rule = if (ruleId.isEmpty()) null else routingDao.repairedRules().find { it.id == ruleId }?.toRoutingRuleData(),
            canUseProcess = SettingsManager.canUseProcessRouting(),
        )
    }

    open fun outboundTagPager(query: String): Flow<PagingData<DropdownOption>> {
        val trimmedQuery = query.trim()
        val escapedQuery = trimmedQuery.normalizeLike()
        val builtinTags = AppConfig.BUILTIN_OUTBOUND_TAGS
            .filter { trimmedQuery.isEmpty() || it.contains(trimmedQuery, ignoreCase = true) }
            .asReversed()
        return Pager(
            config = PagingConfig(
                pageSize = 40,
                initialLoadSize = 80,
                prefetchDistance = 20,
                enablePlaceholders = false
            ),
            pagingSourceFactory = { profileDao.pageRemarks(OUTBOUND_EXCLUDED, escapedQuery) }
        ).flow.map { data ->
            val profiles = data
                .filter { it.remarks !in AppConfig.BUILTIN_OUTBOUND_TAGS }
                .map { DropdownOption(it.remarks, DropdownOption.Source.PROFILE) }
            builtinTags.fold(profiles) { paging, tag ->
                paging.insertHeaderItem(item = DropdownOption(tag, DropdownOption.Source.BUILTIN))
            }
        }
    }

    // ----- Insert / update / remove by id (atomic) -----

    /**
     * New rules land at the top of the list, matching the previous "list.add(0, item)" position.
     * The DAO has no minSortOrder() reader, so the current minimum is read from all() and the new
     * row is placed one SORT_STEP below it.
     */
    open suspend fun insertRule(data: RoutingRuleData): String = runIO("") {
        val id = data.id.ifEmpty { UUID.randomUUID().toString() }
        val minSort = routingDao.all().minOfOrNull { it.sortOrder } ?: 0L
        routingDao.upsert(data.copy(id = id).toRulesetItem().copy(sortOrder = minSort - ProfileItem.SORT_STEP))
        id
    }

    open suspend fun updateRule(data: RoutingRuleData): Boolean = runIO(false) {
        if (routingDao.find(data.id) == null) return@runIO false
        routingDao.upsert(data.toRulesetItem())
        true
    }

    open suspend fun removeRule(ruleId: String): Boolean = runIO(false) {
        if (routingDao.find(ruleId) == null) return@runIO false
        routingDao.delete(ruleId)
        true
    }

    open suspend fun setRuleEnabled(ruleId: String, enabled: Boolean): Boolean = withIO {
        routingDao.setEnabled(ruleId, enabled) == 1
    }

    open suspend fun saveOrder(ids: List<String>) = withIO {
        routingDao.saveOrder(ids)
    }

    // ----- Domain strategy -----

    open suspend fun getDomainStrategy(): String = withIO {
        settings.string(AppConfig.PREF_ROUTING_DOMAIN_STRATEGY).orEmpty()
    }

    open suspend fun setDomainStrategy(value: String) = withIO {
        settings.putString(AppConfig.PREF_ROUTING_DOMAIN_STRATEGY, value)
    }

    // ----- Preset / import / export -----

    open suspend fun importPresets(type: RoutingType, onlyIfEmpty: Boolean): Boolean = withIO {
        SettingsManager.resetRoutingRulesetsFromPresets(app, type, onlyIfEmpty)
    }

    /**
     * Clipboard and scanner imports share this entry point so HTTP(S) URLs behave the same as JSON.
     * Fetch before resetting any rules; retry through the local proxy when direct access fails.
     */
    open suspend fun importRulesets(text: String?, onlyIfEmpty: Boolean): Boolean = withIO {
        val input = text?.trim()?.takeIf { it.isNotEmpty() } ?: return@withIO false
        val url = input.toHttpUrlOrNull()
        val content = if (url == null) {
            input
        } else {
            val request = UrlContentRequest(url = url.toString())
            val direct = HttpUtil.getUrlContent(request)?.takeIf { it.isNotBlank() }
            currentCoroutineContext().ensureActive()
            direct ?: SettingsManager.getHttpPort().takeIf { it != 0 }?.let { httpPort ->
                HttpUtil.getUrlContent(
                    request.copy(
                        httpPort = httpPort,
                        proxyUsername = SettingsManager.getSocksUsername(),
                        proxyPassword = SettingsManager.getSocksPassword()
                    )
                )?.takeIf { it.isNotBlank() }
            } ?: return@withIO false
        }
        // Blocking HTTP calls may finish after the importing screen has been closed.
        currentCoroutineContext().ensureActive()
        SettingsManager.resetRoutingRulesets(content, onlyIfEmpty)
    }

    open suspend fun readClipboard(): String = runIO("") { Utils.getClipboard(app) }

    open suspend fun exportToClipboard(): Boolean = runIO(false) {
        val list = routingDao.all()
        if (list.isEmpty()) return@runIO false
        Utils.setClipboard(app, JsonUtil.toJson(list))
    }

    private companion object {
        val OUTBOUND_EXCLUDED: List<Int> = listOf(EConfigType.CUSTOM.value)
    }
}
