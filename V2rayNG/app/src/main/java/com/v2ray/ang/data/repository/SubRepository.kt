package com.v2ray.ang.data.repository

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.dao.ProfileDao
import com.v2ray.ang.data.dao.SubscriptionDao
import com.v2ray.ang.data.entities.SettingsEntry
import com.v2ray.ang.data.entities.SubscriptionItem
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.DropdownOption
import com.v2ray.ang.dto.subscription.SubChainValidation
import com.v2ray.ang.dto.subscription.SubEditData
import com.v2ray.ang.dto.subscription.SubEditValues
import com.v2ray.ang.dto.subscription.SubUpdateOptions
import com.v2ray.ang.dto.subscription.SubscriptionUpdateResult
import com.v2ray.ang.dto.subscription.SubscriptionSettingData
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.extension.text.normalizeLike
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.handler.SubscriptionUpdater
import com.v2ray.ang.util.QRCodeDecoder
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Shares explicit group-removal events between the main screen and subscription editors. */
@Singleton
open class SubRepository @Inject constructor(
    private val app: Application,
    private val profileDao: ProfileDao,
    private val subscriptionDao: SubscriptionDao,
    private val settings: SettingsStore,
    @IoDispatcher io: CoroutineDispatcher
) : BaseRepository(io) {

    // ---- Read ----

    open fun observeSubscriptions(): Flow<List<SubscriptionItem>> =
        subscriptionDao.observeAll().flowIO()

    open suspend fun loadSubscriptions(): List<SubscriptionSettingData> = withIO {
        subscriptionDao.all().map { item ->
            SubscriptionSettingData(
                guid = item.guid,
                remarks = item.remarks,
                url = item.url,
                lastUpdated = item.lastUpdated,
                enabled = item.enabled
            )
        }
    }

    open suspend fun loadSubscription(subId: String): SubscriptionItem? =
        withIO { subscriptionDao.find(subId) }

    open suspend fun loadEdit(subId: String): SubEditData = withIO {
        SubEditData(
            values = if (subId.isEmpty()) null else subscriptionDao.find(subId)?.toEditValues(),
            confirmRemove = settings.bool(AppConfig.PREF_CONFIRM_REMOVE, false),
        )
    }

    open fun confirmRemove(): Boolean = settings.bool(AppConfig.PREF_CONFIRM_REMOVE, false)

    open suspend fun loadUpdateOptions(): SubUpdateOptions = withIO {
        SubUpdateOptions(
            updateSubscription = settings.bool(AppConfig.PREF_UPDATE_SUBSCRIPTION, false),
            autoTestAfterUpdate = settings.bool(AppConfig.PREF_AUTO_TEST_AFTER_UPDATE_SUBSCRIPTION, false),
            autoRemoveInvalid = settings.bool(AppConfig.PREF_AUTO_REMOVE_INVALID_AFTER_TEST, false),
            autoSortAfterTest = settings.bool(AppConfig.PREF_AUTO_SORT_AFTER_TEST, false)
        )
    }

    /** Entry/exit proxy pickers: replaces SubEditData.profileOptions. */
    open fun profileRemarkPager(query: String): Flow<PagingData<DropdownOption>> =
        Pager(
            config = PagingConfig(
                pageSize = PAGE_SIZE,
                initialLoadSize = INITIAL_LOAD_SIZE,
                prefetchDistance = PREFETCH_DISTANCE,
                enablePlaceholders = false,
            ),
            pagingSourceFactory = {
                profileDao.pageRemarks(EConfigType.complexTypeValues, query.trim().normalizeLike())
            }
        ).flow.map { data ->
            data.map { DropdownOption(it.remarks, DropdownOption.Source.PROFILE) }
        }

    /** Entry / exit chain references are remarks; nothing in the schema validates them. */
    open suspend fun validateChain(prevProfile: String, nextProfile: String): SubChainValidation =
        withIO { AngConfigManager.validateSubChainProfiles(prevProfile, nextProfile) }

    // ---- Write ----

    open suspend fun save(subId: String, values: SubEditValues) = withIO {
        val existing = if (subId.isEmpty()) null else subscriptionDao.find(subId)
        val targetGuid = subId.ifEmpty { Utils.getUuid() }
        val item = (existing ?: SubscriptionItem(guid = targetGuid)).copy(
            guid = targetGuid,
            remarks = values.remarks,
            url = values.url,
            userAgent = values.userAgent,
            requestHeaders = values.requestHeaders,
            filter = values.filter,
            enabled = values.enabled,
            autoUpdate = values.autoUpdate,
            updateInterval = values.updateInterval,
            allowInsecureUrl = values.allowInsecureUrl,
            prevProfile = values.prevProfile,
            nextProfile = values.nextProfile,
        )
        if (subId.isEmpty()) subscriptionDao.insertAtEnd(item) else subscriptionDao.updateEditable(item)
        SubscriptionUpdater.syncOne(subId = targetGuid)
        SettingsChangeManager.makeSetupGroupTab()
    }

    open suspend fun updateItem(subId: String, enabled: Boolean): Boolean = withIO {
        if (subscriptionDao.setEnabled(subId, enabled) == 0) return@withIO false
        SubscriptionUpdater.syncOne(app, subId)
        true
    }

    private val _groupRemoved = MutableSharedFlow<String>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    open val groupRemoved: SharedFlow<String> = _groupRemoved.asSharedFlow()

    open suspend fun remove(subId: String) = withIO {
        SubscriptionUpdater.cancelOne(subId = subId)
        subscriptionDao.removeWithDefault(subId, AppConfig.DEFAULT_SUBSCRIPTION_REMARKS, profileDao)
        settings.refreshSelection()
        SettingsChangeManager.makeSetupGroupTab()
        _groupRemoved.tryEmit(subId)
    }

    open suspend fun saveOrder(guids: List<String>) = withIO {
        subscriptionDao.saveOrder(guids)
        SettingsChangeManager.makeSetupGroupTab()
    }

    open suspend fun saveUpdateOptions(options: SubUpdateOptions) = withIO {
        fun entry(key: String, value: Boolean) = SettingsEntry(key, value.toString(), SettingsStore.KIND_BOOL)
        settings.putAll(
            listOf(
                entry(AppConfig.PREF_UPDATE_SUBSCRIPTION, options.updateSubscription),
                entry(AppConfig.PREF_AUTO_TEST_AFTER_UPDATE_SUBSCRIPTION, options.autoTestAfterUpdate),
                entry(AppConfig.PREF_AUTO_REMOVE_INVALID_AFTER_TEST, options.autoRemoveInvalid),
                entry(AppConfig.PREF_AUTO_SORT_AFTER_TEST, options.autoSortAfterTest)
            )
        )
    }

    // ---- Update ----

    open suspend fun updateAll(
        onProgress: suspend (done: Int, total: Int) -> Unit
    ): SubscriptionUpdateResult = withIO {
        val subs = subscriptionDao.all()
        var acc = SubscriptionUpdateResult()
        onProgress(0, subs.size)
        subs.forEachIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            acc += AngConfigManager.updateConfigViaSub(item)
            onProgress(index + 1, subs.size)
        }
        acc
    }

    /**
     * Refreshes exactly one subscription. The periodic timer is reset afterwards so a manual
     * refresh is not immediately followed by the scheduled one.
     */
    open suspend fun updateOne(subId: String): SubscriptionUpdateResult = withIO {
        AngConfigManager.updateConfigViaSubId(subId)
    }

    /**
     * Enqueues the complete update in WorkManager, including optional test / prune / sort phases.
     *
     * @param subIds restricts the batch; empty means every enabled subscription.
     * @param forced bypasses PREF_UPDATE_SUBSCRIPTION, for an explicitly requested refresh.
     */
    open suspend fun updateInBackground(
        subIds: List<String> = emptyList(),
        forced: Boolean = false,
    ): Boolean = withIO {
        SettingsChangeManager.makeSetupGroupTab()
        val targets = subscriptionDao.all()
            .filter { it.enabled && it.url.isNotEmpty() }
            .filter { subIds.isEmpty() || it.guid in subIds }
            .map { it.guid }
        if (targets.isEmpty()) return@withIO false
        SubscriptionUpdater.enqueueOneTime(app, targets, forced)
    }

    // ---- Share ----

    open suspend fun createQrCode(url: String): Bitmap? = withIO { QRCodeDecoder.createQRCode(url) }

    open suspend fun copyToClipboard(text: String): Boolean = withIO {
        runCatching {
            val manager = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText(null, text))
        }.isSuccess
    }

    private companion object {
        const val PAGE_SIZE = 40
        const val INITIAL_LOAD_SIZE = 80
        const val PREFETCH_DISTANCE = 20
    }
}

private fun SubscriptionItem.toEditValues() = SubEditValues(
    remarks = remarks,
    url = url,
    userAgent = userAgent.orEmpty(),
    requestHeaders = requestHeaders.orEmpty(),
    filter = filter.orEmpty(),
    enabled = enabled,
    autoUpdate = autoUpdate,
    updateInterval = updateInterval,
    allowInsecureUrl = allowInsecureUrl,
    prevProfile = prevProfile,
    nextProfile = nextProfile,
)
