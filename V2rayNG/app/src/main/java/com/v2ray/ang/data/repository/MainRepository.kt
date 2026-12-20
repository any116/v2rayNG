package com.v2ray.ang.data.repository

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.AppDatabase
import com.v2ray.ang.data.StorageBootstrap
import com.v2ray.ang.data.dao.ProfileDao
import com.v2ray.ang.data.dao.ServerRowProjection
import com.v2ray.ang.data.dao.SubscriptionDao
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.connection.ConnectionTestResponse
import com.v2ray.ang.dto.connection.ConnectionTestResult
import com.v2ray.ang.dto.connection.TestNotification
import com.v2ray.ang.dto.connection.TestServiceMessage
import com.v2ray.ang.dto.profile.GroupMapItem
import com.v2ray.ang.dto.profile.ProfileOrderChangedNotification
import com.v2ray.ang.dto.profile.ServerRowItem
import com.v2ray.ang.dto.profile.ServerScrollPosition
import com.v2ray.ang.dto.profile.ServerScrollPositions
import com.v2ray.ang.dto.subscription.SubscriptionUpdateResult
import com.v2ray.ang.enums.profile.ConfigImportSource
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.extension.platform.serializable
import com.v2ray.ang.extension.text.normalizeLike
import com.v2ray.ang.extension.text.nullIfBlank
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.handler.SubscriptionUpdater
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

sealed interface MainServiceEvent {
    data object StateRunning : MainServiceEvent
    data object StateNotRunning : MainServiceEvent
    data object StateStartSuccess : MainServiceEvent
    data class StateStartFailure(val errorMessage: String) : MainServiceEvent
    data object StateStopSuccess : MainServiceEvent
    data object WarnInsecure : MainServiceEvent
    data object WarnRootLanSharing : MainServiceEvent
    data class MeasureDelayResult(val requestId: String, val result: ConnectionTestResult) : MainServiceEvent
    data class MeasureDelayCanceled(val requestId: String) : MainServiceEvent
    data class MeasureConfigSuccess(val requestId: String) : MainServiceEvent
    data class MeasureConfigNotify(val requestId: String, val progress: String) : MainServiceEvent
    data class MeasureConfigFinish(val requestId: String) : MainServiceEvent
    data class MeasureConfigCanceled(val requestId: String) : MainServiceEvent
    data class ProfileOrderChanged(val subscriptionIds: List<String>) : MainServiceEvent
}

/**
 * @Singleton because it owns a process-wide broadcast registration, a replayable service-state
 * snapshot, and a shared event flow. An unscoped instance would register a second receiver every
 * time it is injected and leak the first one, and the extra buffer would split service events
 * between two subscribers.
 */
@Singleton
open class MainRepository @Inject constructor(
    private val app: Application,
    private val profileDao: ProfileDao,
    private val subscriptionDao: SubscriptionDao,
    private val settings: SettingsStore,
    private val db: AppDatabase,
    @IoDispatcher io: CoroutineDispatcher
) : BaseRepository(io) {

    private val receiverRegistered = AtomicBoolean(false)

    private val _serviceEvents = MutableSharedFlow<MainServiceEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    open val serviceEvents: SharedFlow<MainServiceEvent> = _serviceEvents.asSharedFlow()

    /**
     * Last authoritative daemon state observed by this UI process. State events can arrive while
     * no MainViewModel is collecting (for example during Activity recreation), so they cannot be
     * represented only by the non-replayable service event stream.
     */
    private val _serviceState = MutableStateFlow<Boolean?>(null)
    open val serviceState: StateFlow<Boolean?> = _serviceState.asStateFlow()

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val data = intent ?: return
            val content = data.getStringExtra("content")
            val key = data.getIntExtra("key", 0)
            updateServiceState(key)
            val event = when (key) {
                AppConfig.MSG_STATE_RUNNING -> MainServiceEvent.StateRunning
                AppConfig.MSG_STATE_NOT_RUNNING -> MainServiceEvent.StateNotRunning
                AppConfig.MSG_STATE_START_SUCCESS -> MainServiceEvent.StateStartSuccess
                AppConfig.MSG_STATE_START_FAILURE ->
                    MainServiceEvent.StateStartFailure(content.orEmpty())
                AppConfig.MSG_STATE_STOP_SUCCESS -> MainServiceEvent.StateStopSuccess
                AppConfig.MSG_WARN_INSECURE -> MainServiceEvent.WarnInsecure
                AppConfig.MSG_WARN_ROOT_LAN_SHARING -> MainServiceEvent.WarnRootLanSharing
                AppConfig.MSG_MEASURE_DELAY_RESULT -> data
                    .serializable<ConnectionTestResponse>("content")
                    ?.let { MainServiceEvent.MeasureDelayResult(it.requestId, it.result) }
                AppConfig.MSG_MEASURE_DELAY_CANCELED -> content
                    ?.let { MainServiceEvent.MeasureDelayCanceled(it) }
                AppConfig.MSG_MEASURE_CONFIG_SUCCESS -> data
                    .serializable<TestNotification>("content")
                    ?.let { MainServiceEvent.MeasureConfigSuccess(it.requestId) }
                AppConfig.MSG_MEASURE_CONFIG_NOTIFY -> data
                    .serializable<TestNotification>("content")
                    ?.let { MainServiceEvent.MeasureConfigNotify(it.requestId, it.payload) }
                AppConfig.MSG_MEASURE_CONFIG_FINISH -> data
                    .serializable<TestNotification>("content")
                    ?.let { MainServiceEvent.MeasureConfigFinish(it.requestId) }
                AppConfig.MSG_MEASURE_CONFIG_CANCELED -> data
                    .serializable<TestNotification>("content")
                    ?.let { MainServiceEvent.MeasureConfigCanceled(it.requestId) }
                AppConfig.MSG_PROFILE_ORDER_CHANGED -> data
                    .serializable<ProfileOrderChangedNotification>("content")
                    ?.let { MainServiceEvent.ProfileOrderChanged(it.subscriptionIds) }
                else -> null
            }
            event?.let { _serviceEvents.tryEmit(it) }
        }
    }

    private fun updateServiceState(key: Int) {
        when (key) {
            AppConfig.MSG_STATE_RUNNING, AppConfig.MSG_STATE_START_SUCCESS -> _serviceState.value = true
            AppConfig.MSG_STATE_NOT_RUNNING,
            AppConfig.MSG_STATE_START_FAILURE,
            AppConfig.MSG_STATE_STOP_SUCCESS -> _serviceState.value = false
        }
    }

    init {
        if (receiverRegistered.compareAndSet(false, true)) {
            ContextCompat.registerReceiver(
                app, serviceReceiver,
                IntentFilter(AppConfig.BROADCAST_ACTION_ACTIVITY),
                Utils.receiverFlags()
            )
            MessageHelper.sendMsg2Service(app, AppConfig.MSG_REGISTER_CLIENT, "")
        }
    }

    /**
     * Suspends until this process' storage bootstrap (integrity check and settings refresh) and
     * the settings snapshot are both ready. Throws [StorageNotReadyException] when
     * the current attempt failed; callers must surface that instead of continuing with coded
     * defaults.
     */
    open suspend fun awaitReady() {
        StorageBootstrap.awaitReady()
        settings.awaitReady()
    }

    /**
     * Non-suspending, SIDE-EFFECT-FREE fast path: lets a recreated Activity seed its
     * `ready = true` and skip the boot spinner frame. It must stay pure — the state seeding and
     * the observer start belong to [awaitReady], which runs from a LaunchedEffect, never during
     * composition.
     */
    open fun isReadyNow(): Boolean = StorageBootstrap.isReady && settings.isReady

    /** Re-runs a failed storage bootstrap. No-op while running or after success. */
    open fun retryBootstrap(): Boolean = StorageBootstrap.retry()

    // ---- Preferences: snapshot reads, stay synchronous ----

    open fun selectedGroupId(): String = settings.string(AppConfig.CACHE_SUBSCRIPTION_ID, "").orEmpty()

    open suspend fun setSelectedGroupId(id: String) = settings.putString(AppConfig.CACHE_SUBSCRIPTION_ID, id)

    internal open fun scrollPositions(): ServerScrollPositions? {
        val saved = JsonUtil.parseString(settings.string(AppConfig.CACHE_SERVER_SCROLL_POSITIONS)) ?: return null
        return ServerScrollPositions(
            lists = decodeScrollPositions(saved.get("lists") as? JsonObject),
            grids = decodeScrollPositions(saved.get("grids") as? JsonObject)
        )
    }

    internal open suspend fun setScrollPositions(positions: ServerScrollPositions) = withIO {
        val saved = JsonUtil.toJson(mapOf(
            "lists" to encodeScrollPositions(positions.lists),
            "grids" to encodeScrollPositions(positions.grids)
        ))
        settings.putString(AppConfig.CACHE_SERVER_SCROLL_POSITIONS, saved)
    }

    private fun encodeScrollPositions(positions: Map<String, ServerScrollPosition>) =
        positions.mapValues { (_, position) -> listOf(position.index, position.offset, position.guid.orEmpty()) }

    private fun decodeScrollPositions(saved: JsonObject?): Map<String, ServerScrollPosition> = buildMap {
        saved?.entrySet()?.forEach { (groupId, value) ->
            val fields = value as? JsonArray ?: return@forEach
            if (fields.size() != 3) return@forEach
            val index = (fields[0] as? JsonPrimitive)?.asString?.toIntOrNull() ?: return@forEach
            val offset = (fields[1] as? JsonPrimitive)?.asString?.toIntOrNull() ?: return@forEach
            val guid = (fields[2] as? JsonPrimitive)?.asString.nullIfBlank()
            if (index >= 0 && offset >= 0) put(groupId, ServerScrollPosition(index, offset, guid))
        }
    }

    open fun selectedGuid(): String? = settings.string(SettingsStore.KEY_SELECTED_SERVER).nullIfBlank()

    open suspend fun setSelectedGuid(guid: String): Boolean = withIO {
        val accepted = profileDao.selectProfile(guid)
        syncSelectedSnapshot()
        accepted
    }

    open fun confirmRemove(): Boolean = settings.bool(AppConfig.PREF_CONFIRM_REMOVE, false)
    open fun doubleColumnDisplay(): Boolean = settings.bool(AppConfig.PREF_DOUBLE_COLUMN_DISPLAY, false)
    open fun isVpnMode(): Boolean = SettingsManager.isVpnMode()
    open fun isProxySharing(): Boolean = settings.bool(AppConfig.PREF_PROXY_SHARING)
    open fun promotionUrl(): String = "${Utils.decode(AppConfig.APP_PROMOTION_URL)}?t=${System.currentTimeMillis()}"

    // ---- Groups ----

    /** Bumped when a preference that shapes the tab list changes; the subscription table drives the rest. */
    private val groupRefresh = MutableStateFlow(0)

    open fun refreshGroups() {
        groupRefresh.value += 1
    }

    open fun observeGroups(): Flow<List<GroupMapItem>> =
        combine(subscriptionDao.observeAll(), groupRefresh) { subs, _ ->
            buildList {
                if (settings.bool(AppConfig.PREF_GROUP_ALL_DISPLAY)) {
                    add(GroupMapItem(id = "", remarks = ""))
                }
                subs.forEach { add(GroupMapItem(id = it.guid, remarks = it.remarks)) }
            }
        }.flowIO()

    /**
     * Includes the "All" bucket and empty subscriptions (count 0). The two branches of
     * ProfileDao.observeCounts partition the profiles table, so the "All" total is their sum:
     * one table scan per invalidation instead of two — and, more importantly, the "All" badge
     * and the per-group badges now come from the SAME snapshot. The previous two-Flow combine
     * could publish a total that did not match the sum of the badges.
     */
    open fun observeCounts(query: String): Flow<Map<String, Int>> {
        val escaped = query.trim().normalizeLike()
        return combine(profileDao.observeCounts(escaped), groupRefresh) { perGroup, _ ->
            buildMap {
                if (settings.bool(AppConfig.PREF_GROUP_ALL_DISPLAY)) put("", perGroup.sumOf { it.count })
                perGroup.forEach { put(it.groupId, it.count) }
            }
        }.flowIO()
    }

    // ---- Paging ----

    /**
     * The only list entry point. Display strings are assembled here, not in Composables.
     * enablePlaceholders = true so LazyColumn knows the full itemCount and
     * LocateSelectedServer can scroll into a not-yet-loaded region.
     */
    open fun serverPager(groupId: String, query: String): Flow<PagingData<ServerRowItem>> {
        val pagingQuery = query.trim()
        val escaped = pagingQuery.normalizeLike()
        val showBadge = groupId.isEmpty()
        return Pager(
            config = PagingConfig(
                pageSize = PAGE_SIZE,
                initialLoadSize = INITIAL_LOAD_SIZE,
                prefetchDistance = PREFETCH_DISTANCE,
                enablePlaceholders = true,
                jumpThreshold = JUMP_THRESHOLD
            ),
            pagingSourceFactory = { profileDao.pageServers(groupId, escaped) }
        ).flow.map { paging -> paging.map { row -> row.toRowItem(showBadge, pagingQuery) } }
    }

    private fun ServerRowProjection.toRowItem(showBadge: Boolean, pagingQuery: String) = ServerRowItem(
        guid = guid,
        remarks = remarks,
        statistics = description.nullIfBlank()
            ?: AngConfigManager.generateDescription(server, serverPort),
        typeDescription = protocolDescription(this),
        subscriptionBadge = if (showBadge) subscriptionInitial.orEmpty() else "",
        configType = configType,
        testDelayMillis = testDelayMillis,
        pagingQuery = pagingQuery
    )

    // ---- Position queries ----

    open suspend fun subscriptionIdOf(guid: String): String =
        withIO { profileDao.subscriptionIdOf(guid).orEmpty() }

    open suspend fun indexOf(groupId: String, query: String, guid: String): Int? =
        withIO { profileDao.indexOf(groupId, query.trim().normalizeLike(), guid) }

    open suspend fun guidsInScope(groupId: String, query: String): List<String> =
        withIO { profileDao.guidsInScope(groupId, query.trim().normalizeLike()) }

    /** Single-row UPDATE inside a transaction; no job chain needed on the caller side. */
    open suspend fun moveServer(groupId: String, query: String, movedGuid: String, toIndex: Int) =
        withIO {
            profileDao.moveProfileToIndex(groupId, query.trim().normalizeLike(), movedGuid, toIndex)
        }

    // ---- Mutations ----

    open suspend fun removeServers(guids: List<String>): Int = withIO {
        profileDao.deleteProfiles(guids).also { syncSelectedSnapshot() }
    }

    open suspend fun removeAllServers(): Int = withIO {
        profileDao.deleteAll().also { syncSelectedSnapshot() }
    }

    open suspend fun removeDuplicateServers(groupId: String, query: String): Int = withIO {
        profileDao.backfillDedupeKeys(groupId)
        val targets = profileDao.duplicateGuids(groupId, query.trim().normalizeLike(), EConfigType.complexTypeValues)
        profileDao.deleteProfiles(targets).also { syncSelectedSnapshot() }
    }

    open suspend fun removeInvalidServers(groupId: String, query: String): Int = withIO {
        val targets = profileDao.invalidGuids(groupId, query.trim().normalizeLike())
        profileDao.deleteProfiles(targets).also { syncSelectedSnapshot() }
    }

    open suspend fun sortByTestResults(groupIds: List<String>) = withIO {
        val targets = groupIds.ifEmpty { subscriptionDao.allGuids() }
        targets.forEach { profileDao.sortByDelay(it) }
    }

    open suspend fun clearTestResults(guids: List<String>) = withIO {
        guids.chunked(ProfileDao.SQLITE_VAR_LIMIT).forEach { profileDao.clearDelays(it) }
    }

    /** ProfileDao repoints SELECTED_SERVER inside its own transactions; realign this process. */
    private suspend fun syncSelectedSnapshot() {
        settings.refreshSelection()
    }

    // ---- Import / subscription ----

    open suspend fun importBatchConfig(text: String, groupId: String): Pair<Int, Int> =
        withIO { AngConfigManager.importBatchConfig(text, groupId, true) }

    /** Keep file imports out of a full readText() allocation; the provider stream is reopened for sniffing. */
    open suspend fun importConfigFromUri(uri: Uri, groupId: String): Pair<Int, Int> = withIO {
        AngConfigManager.importConfig(
            openReader = {
                app.contentResolver.openInputStream(uri)?.bufferedReader()
                    ?: throw IOException("Unable to open configuration file")
            },
            subid = groupId,
            append = true,
            source = ConfigImportSource.USER_INPUT
        )
    }

    open suspend fun updateSubscriptions(groupId: String): SubscriptionUpdateResult = withIO {
        if (groupId.isEmpty()) {
            AngConfigManager.updateConfigViaSubAll()
        } else {
            val item = subscriptionDao.find(groupId) ?: return@withIO SubscriptionUpdateResult()
            AngConfigManager.updateConfigViaSub(item)
        }
    }

    // ---- Share / clipboard ----

    open suspend fun exportToClipboard(guids: List<String>): Int =
        withIO { AngConfigManager.shareNonCustomConfigsToClipboard(app, guids) }

    open suspend fun share2QRCode(guid: String): Bitmap? =
        withIO { AngConfigManager.share2QRCode(guid) }

    open suspend fun share2Clipboard(guid: String): Boolean =
        withIO { AngConfigManager.share2Clipboard(app, guid) == 0 }

    open suspend fun shareFullContent(guid: String): Boolean =
        withIO { AngConfigManager.shareFullContent2Clipboard(app, guid) == 0 }

    open suspend fun readClipboard(): String = withIO {
        runCatching { Utils.getClipboard(app) }
            .onFailure { LogUtil.e(AppConfig.TAG, "Failed to read clipboard", it) }
            .getOrDefault("")
    }

    // ---- Test service IPC ----

    open suspend fun startBatchTest(
        requestId: String,
        groupId: String,
        guids: List<String>,
        onlyTcp: Boolean
    ) = withIO {
        MessageHelper.sendMsg2TestService(
            app,
            TestServiceMessage(
                key = AppConfig.MSG_MEASURE_CONFIG_START,
                requestId = requestId,
                subscriptionId = groupId,
                serverGuids = guids,
                onlyTcp = onlyTcp
            )
        )
    }

    /** An empty [requestId] cancels every batch request the service still owns. */
    open suspend fun cancelBatchTest(requestId: String) = withIO { sendCancelBatchTest(requestId) }

    private suspend fun sendCancelBatchTest(requestId: String) =
        MessageHelper.sendMsg2TestService(
            app,
            TestServiceMessage(key = AppConfig.MSG_MEASURE_CONFIG_CANCEL, requestId = requestId)
        )

    open suspend fun testCurrentServer(requestId: String) = withIO {
        MessageHelper.sendMsg2ServiceForResult(app, AppConfig.MSG_MEASURE_DELAY, requestId) { handled ->
            if (!handled) _serviceEvents.tryEmit(MainServiceEvent.MeasureDelayCanceled(requestId))
        }
    }

    /**
     * Deferred startup work (asset copy + subscription worker sync) is I/O heavy; the ViewModel
     * now holds it back until the first list page settles. NOTE: initAssets is also called
     * (idempotently) from CoreStartup.refreshPreferences — core startup must never depend on
     * this having run, because a fresh install with an empty list settles the first page late.
     */
    open suspend fun prepare() = withIO {
        SettingsManager.initAssets(app, app.assets)
        SubscriptionUpdater.sync(app)
        Unit
    }

    private companion object {
        const val PAGE_SIZE = 40
        const val INITIAL_LOAD_SIZE = 80
        const val PREFETCH_DISTANCE = 20
        const val JUMP_THRESHOLD = 240
    }
}

private fun protocolDescription(row: ServerRowProjection): String {
    if (row.configType.isComplex) return row.configType.name
    val parts = mutableListOf(row.configType.name)
    val network = row.network
    // Hysteria/Hysteria2 store their own scheme name as the transport, so repeating it printed the
    // protocol twice ("HYSTERIA2 / hysteria"); the transport token is dropped, security is kept.
    val repeatedTransport = network != null && network.equals(EConfigType.HYSTERIA.name, ignoreCase = true)
    if (!network.isNullOrBlank() &&
        !network.equals("tcp", ignoreCase = true) &&
        !repeatedTransport
    ) {
        parts += network
    }
    val security = row.security
    if (!security.isNullOrBlank()) {
        parts += if (row.insecure == true && security.equals("tls", ignoreCase = true)) {
            "$security insecure"
        } else {
            security
        }
    }
    return parts.joinToString(" / ")
}
