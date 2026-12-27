package com.v2ray.ang.ui.main

import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.v2ray.ang.R
import com.v2ray.ang.contracts.ServiceStartNotice
import com.v2ray.ang.contracts.ServiceStartResult
import com.v2ray.ang.data.repository.CheckUpdateRepository
import com.v2ray.ang.data.repository.MainRepository
import com.v2ray.ang.data.repository.MainServiceEvent
import com.v2ray.ang.data.repository.SubRepository
import com.v2ray.ang.dto.connection.ConnectionTestResult
import com.v2ray.ang.dto.profile.ServerRowItem
import com.v2ray.ang.dto.profile.ServerScrollPositions
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseText
import com.v2ray.ang.ui.base.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

private const val SEARCH_DEBOUNCE_MS = 300L
private const val COUNT_SHARING_TIMEOUT_MS = 5_000L
private const val MAX_CACHED_PAGERS = 6

/** Upper bound for holding back prepare() when the first page never reports. */
private const val FIRST_PAGE_TIMEOUT_MS = 3_000L

@HiltViewModel
class MainViewModel @Inject constructor(
    private val repo: MainRepository,
    private val subRepo: SubRepository,
    private val checkUpdateRepo: CheckUpdateRepository
) : BaseViewModel<MainUiState, MainAction>(
    // Storage may still be bootstrapping: onStorageReady() fills snapshot-backed fields.
    MainUiState(
        selectedGroupId = "",
        selectedGuid = null,
        confirmRemove = false,
        doubleColumnDisplay = false
    )
) {

    private val query = MutableStateFlow("")

    /** Empty query passes through immediately so the first screen is not delayed. */
    @OptIn(FlowPreview::class)
    private val debouncedQuery = query
        .debounce { if (it.isEmpty()) 0L else SEARCH_DEBOUNCE_MS }
        .distinctUntilChanged()

    /**
     * cachedIn() shares through shareIn(scope, Lazily): once started, the upstream lives as long
     * as the scope. Under viewModelScope that meant two problems: dropping an entry from the map
     * did NOT stop it, so an evicted group kept its PagingSource alive and re-queried on every
     * table invalidation; and the scope ran on Main.immediate, so the PagingData.map row
     * assembly in MainRepository.serverPager (generateDescription for the initial 80-row load)
     * executed on the main thread right before the first frame. Note that flowOn() upstream of
     * cachedIn does NOT fix the thread — it only moves the outer Flow<PagingData<T>>; the
     * page-event flow is collected inside the cachedIn scope. Each entry therefore owns a child
     * scope on Dispatchers.Default that is cancelled on eviction.
     *
     * Eviction safety: HorizontalPager uses beyondViewportPageCount = 0, so at most two pages are
     * composed and those two are always the two most recent accesses (servers() is called from
     * remember(groupId, handles), once per page composition). An entry can only become eldest
     * after MAX_CACHED_PAGERS other groups were composed after it.
     * IF beyondViewportPageCount IS EVER RAISED, RAISE MAX_CACHED_PAGERS TOO: a cancelled scope
     * leaves its page stuck on an empty list — silently, without an error state.
     */
    private class CachedPager(
        val scope: CoroutineScope,
        val flow: Flow<PagingData<ServerRowItem>>
    )

    /** Single lock for [pagers]. Previously @Synchronized (this) and synchronized(pagers) mixed. */
    private val pagerLock = Any()

    private val pagers = object : LinkedHashMap<String, CachedPager>(MAX_CACHED_PAGERS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedPager>): Boolean {
            val evict = size > MAX_CACHED_PAGERS
            if (evict) eldest.value.scope.cancel()
            return evict
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun servers(groupId: String): Flow<PagingData<ServerRowItem>> = synchronized(pagerLock) {
        pagers.getOrPut(groupId) {
            val scope = CoroutineScope(
                SupervisorJob(viewModelScope.coroutineContext[Job]) + Dispatchers.Default
            )
            CachedPager(
                scope = scope,
                flow = debouncedQuery
                    .flatMapLatest { repo.serverPager(groupId, it) }
                    .cachedIn(scope)
            )
        }.flow
    }

    private fun retainPagers(validIds: Set<String>) = synchronized(pagerLock) {
        val iterator = pagers.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in validIds) {
                entry.value.scope.cancel()
                iterator.remove()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val counts: StateFlow<Map<String, Int>> =
        debouncedQuery
            .flatMapLatest { repo.observeCounts(it) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(COUNT_SHARING_TIMEOUT_MS),
                emptyMap()
            )

    private val countFlows = ConcurrentHashMap<String, StateFlow<Int>>()

    fun serverCount(groupId: String): StateFlow<Int> =
        countFlows.computeIfAbsent(groupId) {
            counts.map { it[groupId] ?: 0 }
                .distinctUntilChanged()
                .stateIn(
                    viewModelScope,
                    SharingStarted.WhileSubscribed(COUNT_SHARING_TIMEOUT_MS),
                    counts.value[groupId] ?: 0
                )
        }

    private var currentTestId: String? = null
    private var batchTestId: String? = null
    private var batchGroupId: String? = null
    private var batchStartJob: Job? = null
    private var batchStopJob: Job? = null
    private var autoUpdateCheckJob: Job? = null
    private var autoCheckPreRelease: Boolean? = null

    private var initialized = false
    private var mainScreenVisible = false
    private val groupsReady = CompletableDeferred<Unit>()
    private val firstPageShown = CompletableDeferred<Unit>()
    private var selectionSeeded = false
    private var groupSelectionWriteJob: Job? = null
    private var serverSelectionWriteJob: Job? = null
    private val scrollAnchorJobs = ConcurrentHashMap<String, Job>()
    private var savedScrollPositions: ServerScrollPositions? = null
    private var scrollPositionsWriteJob: Job? = null

    /** Main-thread only: awaitReady() is always called from MainActivity's LaunchedEffect. */
    private var storageReadyHandled = false

    init {
        observeServiceState()
        observeServiceEvents()
        observeGroupRemovals()
    }

    /**
     * Pure predicate. Lets MainActivity seed `ready = true` for a recreated Activity whose
     * process already finished the bootstrap, so no spinner frame is drawn. It performs NO
     * seeding: that happens exactly once, in [awaitReady] — the former version seeded state
     * from a remember{} block, a side effect in composition that also ran on compositions that
     * were then discarded. awaitReady() returns immediately once the barrier is open, so the
     * fast path survives with the seeding moved back behind LaunchedEffect.
     */
    fun isStorageReadyNow(): Boolean = repo.isReadyNow()

    suspend fun awaitReady() {
        repo.awaitReady()
        onStorageReady()
    }

    fun retryStorage() {
        repo.retryBootstrap()
    }

    /** Cold-start seeds only; live viewports remain owned by the screen. Called after the storage gate. */
    internal fun initialScrollPositions(): ServerScrollPositions =
        savedScrollPositions ?: repo.scrollPositions() ?: ServerScrollPositions.Empty

    private fun onStorageReady() {
        if (storageReadyHandled) return
        storageReadyHandled = true
        savedScrollPositions = initialScrollPositions()
        setState {
            copy(
                selectedGuid = repo.selectedGuid(),
                confirmRemove = repo.confirmRemove(),
                doubleColumnDisplay = repo.doubleColumnDisplay()
            )
        }
        observeGroups()
    }

    override fun onAction(action: MainAction) {
        when (action) {
            MainAction.Initialize -> initialize()
            MainAction.CheckForUpdates -> checkForUpdatesAutomatically()
            is MainAction.ScreenVisibilityChanged -> mainScreenVisible = action.visible
            MainAction.FirstPageShown -> onFirstPageShown()
            MainAction.RefreshGroups -> repo.refreshGroups()
            MainAction.ToggleService -> if (state.isRunning) platform(MainEvent.StopService) else startCore()
            is MainAction.ServiceStartCompleted -> handleServiceStartResult(action.result)
            MainAction.RestartService -> restartCore()
            MainAction.StatusBarClick -> when {
                state.isTesting -> cancelTesting()
                state.isRunning -> testCurrentServer()
                else -> Unit
            }
            MainAction.TestAllServers -> testAll(onlyTcp = true)
            MainAction.TestRealAllServers -> testAll(onlyTcp = false)
            MainAction.CancelTesting -> cancelTesting()
            MainAction.RemoveAllServers -> removeAllServers()
            MainAction.RemoveDuplicateServers -> removeDuplicateServers()
            MainAction.RemoveInvalidServers -> removeInvalidServers()
            MainAction.SortByTestResults -> sortByTestResults()
            MainAction.UpdateSubscriptions -> updateSubscriptions()
            MainAction.OpenUpdateOptions -> launch(loading = true) {
                val groupId = state.selectedGroupId
                val options = subRepo.loadUpdateOptions()
                setState { copy(updateOptions = options) }
                platform(MainEvent.ShowUpdateOptions(groupId))
            }
            is MainAction.UpdateOptionsChanged -> setState { copy(updateOptions = action.options) }
            is MainAction.ConfirmUpdateOptions -> confirmUpdateOptions(action.groupId)
            MainAction.ExportAll -> exportAll()
            MainAction.ImportFromQrCode -> navigate(AppRoute.Scanner)
            MainAction.ImportFromFile -> platform(MainEvent.PickConfigFile(state.selectedGroupId))
            MainAction.ImportFromClipboard -> launch(loading = true) { importBatchConfig(repo.readClipboard()) }
            is MainAction.ConfigFileSelected -> launch(loading = true) {
                showImportResult(repo.importConfigFromUri(action.uri, action.groupId))
            }
            is MainAction.ImportBatchConfig -> launch(loading = true) { importBatchConfig(action.configText) }
            is MainAction.SelectGroup -> selectGroup(action.groupId)
            is MainAction.SelectServer -> selectServer(action.guid)
            is MainAction.RemoveServer -> removeServer(action.guid)
            is MainAction.MoveServer -> moveServer(action)
            is MainAction.Search -> filterConfig(action.query)
            is MainAction.SetSearchActive -> setSearchActive(action.active)
            MainAction.LocateSelectedServer -> locateSelectedServer()
            MainAction.LocateFailed -> toastError()
            is MainAction.RestoreScrollAnchor -> restoreScrollAnchor(action)
            is MainAction.CancelScrollAnchorRestore -> scrollAnchorJobs.remove(action.requestId)?.cancel()
            is MainAction.CheckpointScrollPosition -> checkpointScrollPosition(action)
            is MainAction.AddServer -> navigate(
                AppRoute.ServerEdit(
                    configType = action.configType.value,
                    subscriptionId = state.selectedGroupId,
                    isRunning = state.isRunning
                )
            )
            is MainAction.EditServer -> navigate(
                AppRoute.ServerEdit(
                    configType = action.configType.value,
                    guid = action.guid,
                    subscriptionId = state.selectedGroupId,
                    isRunning = state.isRunning
                )
            )
            is MainAction.ShareQrCode -> launch {
                val bitmap = repo.share2QRCode(action.guid)
                if (bitmap == null) toastError() else platform(MainEvent.ShowQrCode(bitmap))
            }
            is MainAction.ShareClipboard -> launch {
                if (repo.share2Clipboard(action.guid)) toastSuccess() else toastError()
            }
            is MainAction.ShareFullContent -> launch {
                if (repo.shareFullContent(action.guid)) toastSuccess() else toastError()
            }
            is MainAction.Navigate -> navigate(action.route)
            MainAction.OpenPromotion -> navigate(AppRoute.OpenUrl(repo.promotionUrl()))
            is MainAction.ResultReceived -> handleResult(action.result)
        }
    }

    private fun observeGroups() = launch(onError = {}) {
        repo.observeGroups().collect { groups ->
            val validIds = groups.mapTo(HashSet()) { it.id }
            retainPagers(validIds)
            countFlows.keys.removeAll { it !in validIds }
            retainScrollPositions(validIds)

            val seededId = if (!selectionSeeded && groups.isNotEmpty()) {
                selectionSeeded = true
                val saved = repo.selectedGroupId()
                if (saved in validIds) saved
                else groups.first().id.also { persistSelectedGroup(it) }
            } else if (state.selectedGroupId.isEmpty() && groups.isNotEmpty() && "" !in validIds) {
                // Unlike a missing subscription, All is omitted only when its display setting
                // is disabled. Resolve this explicitly instead of relying on a Pager fallback.
                groups.first().id.also { persistSelectedGroup(it) }
            } else {
                null
            }

            setState {
                copy(
                    groups = groups,
                    selectedGroupId = seededId ?: selectedGroupId,
                    selectedGuid = repo.selectedGuid()
                )
            }
            if (!groupsReady.isCompleted) groupsReady.complete(Unit)
            // No groups means MainContent returns early and no GroupPagerPage ever composes,
            // so nothing would ever report the first page: prepare() would sit out the full
            // timeout and reportFullyDrawn() would never fire.
            if (groups.isEmpty()) onFirstPageShown()
        }
    }

    private fun observeGroupRemovals() = launch(onError = {}) {
        subRepo.groupRemoved.collect { removed ->
            if (state.selectedGroupId != removed) return@collect
            // Removing the active subscription should return to All when that tab is visible,
            // regardless of the order in which the current group snapshot lists the tabs.
            val next = state.groups.firstOrNull { it.id.isEmpty() }?.id
                ?: state.groups.firstOrNull { it.id != removed }?.id
                ?: ""
            setState { copy(selectedGroupId = next) }
            persistSelectedGroup(next)
        }
    }

    /**
     * prepare() (asset copy + subscription worker sync) is I/O heavy. It used to start as soon
     * as the group list arrived, i.e. racing the first page query on the same dispatcher. It
     * now waits for the first page to settle, bounded by FIRST_PAGE_TIMEOUT_MS. Core startup
     * does not depend on this having run — CoreStartup copies the assets itself.
     */
    private fun initialize() {
        if (initialized) return
        initialized = true
        launch(onError = {}) {
            groupsReady.await()
            withTimeoutOrNull(FIRST_PAGE_TIMEOUT_MS) { firstPageShown.await() }
            repo.prepare()
        }
    }

    private fun autoCheckChannel(): Boolean? =
        if (checkUpdateRepo.isAutoCheckEnabled()) checkUpdateRepo.isCheckPreRelease() else null

    private fun checkForUpdatesAutomatically() {
        val includePreRelease = autoCheckChannel()
        if (includePreRelease == autoCheckPreRelease) return
        autoUpdateCheckJob?.cancel()
        autoCheckPreRelease = includePreRelease
        setState { copy(updateVersion = null) }
        if (includePreRelease == null) return

        autoUpdateCheckJob = launch(onError = { autoCheckPreRelease = null }) {
            val update = try {
                checkUpdateRepo.checkForUpdate(includePreRelease)
            } finally {
                ensureActive()
            }
            if (autoCheckChannel() != includePreRelease) {
                autoCheckPreRelease = null
            } else if (update != null) {
                setState { copy(updateVersion = update.version) }
                platform(MainEvent.UpdateAvailable(update))
            }
        }
    }

    private fun onFirstPageShown() {
        if (firstPageShown.complete(Unit)) platform(MainEvent.ReportFullyDrawn)
    }

    private fun handleResult(result: BaseResult) {
        if (result is BaseResult.Selected) {
            result.values.firstOrNull()?.takeIf { it.isNotBlank() }?.let { text ->
                launch(loading = true) { importBatchConfig(text) }
            }
            return
        }
        val confirmRemove = repo.confirmRemove()
        val doubleColumn = repo.doubleColumnDisplay()
        setState { copy(confirmRemove = confirmRemove, doubleColumnDisplay = doubleColumn) }
        if (result.refreshList) repo.refreshGroups()
        if (result.restartService && state.isRunning) restartCore()
    }

    private fun handleServiceStartResult(result: ServiceStartResult) {
        when (result.notice) {
            ServiceStartNotice.ProxySharingWarning -> toast(R.string.toast_warning_pref_proxysharing_short)
            ServiceStartNotice.Starting -> toast(R.string.toast_services_start)
            null -> Unit
        }
        if (result is ServiceStartResult.Rejected) {
            result.reason?.takeIf(String::isNotBlank)?.let { toastError(it) }
        }
    }

    private fun startCore() {
        if (state.selectedGuid.isNullOrEmpty()) {
            toast(R.string.title_file_chooser)
            return
        }
        platform(
            MainEvent.StartService(
                requireVpnPermission = repo.isVpnMode(),
                requireLocalNetwork = repo.isProxySharing()
            )
        )
    }

    private fun restartCore() {
        if (state.selectedGuid.isNullOrEmpty()) {
            toast(R.string.title_file_chooser)
            return
        }
        platform(
            MainEvent.RestartService(
                stopFirst = state.isRunning,
                requireVpnPermission = repo.isVpnMode(),
                requireLocalNetwork = repo.isProxySharing()
            )
        )
    }

    private fun observeServiceState() = launch(onError = {}) {
        repo.serviceState.collect { running ->
            running?.let { onRunningChanged(it, keepTestingText = true) }
        }
    }

    private fun observeServiceEvents() = launch(onError = {}) {
        repo.serviceEvents.collect(::handleServiceEvent)
    }

    private fun handleServiceEvent(event: MainServiceEvent) {
        when (event) {
            // The replayable repository state handles these handshake messages. Keeping them in
            // the event protocol avoids changing the IPC contract for other process-local users.
            MainServiceEvent.StateRunning, MainServiceEvent.StateNotRunning -> Unit
            MainServiceEvent.StateStartSuccess -> {
                toastSuccess(R.string.toast_services_success)
                onRunningChanged(true)
            }
            is MainServiceEvent.StateStartFailure -> {
                if (event.errorMessage.isNotBlank()) toastError(event.errorMessage)
                else toastError(R.string.toast_services_failure)
                onRunningChanged(false)
            }
            MainServiceEvent.StateStopSuccess -> onRunningChanged(false)
            MainServiceEvent.WarnInsecure -> toastError(R.string.toast_allow_insecure_deprecated)
            MainServiceEvent.WarnRootLanSharing -> toastError(R.string.toast_root_lan_sharing_failed)
            is MainServiceEvent.MeasureDelayResult -> onCurrentTestResult(event.requestId, event.result)
            is MainServiceEvent.MeasureDelayCanceled -> onCurrentTestCanceled(event.requestId)
            is MainServiceEvent.MeasureConfigNotify -> onBatchProgress(event.requestId, event.progress)
            is MainServiceEvent.ProfileOrderChanged -> onProfileOrderChanged(event.subscriptionIds)
            // Row delays now arrive through the profile_stats PagingSource invalidation.
            is MainServiceEvent.MeasureConfigSuccess -> Unit
            is MainServiceEvent.MeasureConfigFinish -> releaseBatch(event.requestId)
            is MainServiceEvent.MeasureConfigCanceled -> releaseBatch(event.requestId)
        }
    }

    private fun onProfileOrderChanged(subscriptionIds: List<String>) {
        if (!mainScreenVisible) return
        val groupId = when {
            state.selectedGroupId.isEmpty() && state.groups.any { it.id.isEmpty() } -> ""
            state.selectedGroupId in subscriptionIds -> state.selectedGroupId
            else -> return
        }
        synchronized(pagerLock) { pagers.remove(groupId)?.scope?.cancel() }
        platform(MainEvent.ScrollToTop(groupId))
    }

    private fun onRunningChanged(running: Boolean, keepTestingText: Boolean = false) {
        currentTestId = null
        setState {
            copy(
                isRunning = running,
                status = when {
                    keepTestingText && isTesting -> status
                    running -> MainStatus.Connected
                    else -> MainStatus.Disconnected
                }
            )
        }
    }

    private fun newRequestId(): String = UUID.randomUUID().toString()

    private fun testCurrentServer() {
        val requestId = newRequestId()
        currentTestId = requestId
        setState { copy(status = MainStatus.Testing) }
        launch(onError = { onCurrentTestCanceled(requestId) }) {
            repo.testCurrentServer(requestId)
        }
    }

    private fun onCurrentTestResult(requestId: String, result: ConnectionTestResult) {
        if (requestId != currentTestId) return
        currentTestId = null
        if (batchTestId != null) return
        setState { copy(status = MainStatus.ConnectionTest(result)) }
    }

    private fun onCurrentTestCanceled(requestId: String) {
        if (requestId != currentTestId) return
        currentTestId = null
        applyIdleStatus()
    }

    private fun applyIdleStatus() {
        if (batchTestId != null) return
        if (currentTestId != null) {
            setState { copy(status = MainStatus.Testing) }
            return
        }
        setState { copy(status = if (isRunning) MainStatus.Connected else MainStatus.Disconnected) }
    }

    private fun selectGroup(id: String) {
        if (state.groups.none { it.id == id }) return
        if (state.selectedGroupId == id) return
        setState { copy(selectedGroupId = id) }
        persistSelectedGroup(id)
    }

    /** Preserve tap order, including queued writes when the Activity's ViewModel is cleared. */
    private fun persistSelectedGroup(id: String) {
        val previous = groupSelectionWriteJob
        groupSelectionWriteJob = launch(onError = {}) {
            withContext(NonCancellable) {
                previous?.join()
                repo.setSelectedGroupId(id)
            }
        }
    }

    private fun checkpointScrollPosition(action: MainAction.CheckpointScrollPosition) {
        val positions = savedScrollPositions ?: return
        val (groupId, isGrid, position) = action
        if (state.groups.none { it.id == groupId }) return
        val updated = if (isGrid) {
            positions.copy(grids = positions.grids + (groupId to position))
        } else {
            positions.copy(lists = positions.lists + (groupId to position))
        }
        persistScrollPositions(updated)
    }

    private fun retainScrollPositions(validIds: Set<String>) {
        val positions = savedScrollPositions ?: return
        // The All tab may be temporarily hidden rather than removed.
        persistScrollPositions(positions.copy(
            lists = positions.lists.filterKeys { it.isEmpty() || it in validIds },
            grids = positions.grids.filterKeys { it.isEmpty() || it in validIds }
        ))
    }

    private fun persistScrollPositions(positions: ServerScrollPositions) {
        if (positions == savedScrollPositions) return
        savedScrollPositions = positions
        // A newer checkpoint must not be overwritten by an older one still finishing on IO.
        val previous = scrollPositionsWriteJob
        scrollPositionsWriteJob = launch(onError = {}) {
            withContext(NonCancellable) {
                previous?.join()
                repo.setScrollPositions(positions)
            }
        }
    }

    private fun setSearchActive(active: Boolean) {
        if (active == state.isSearchActive) return
        setState { copy(isSearchActive = active) }
        if (!active) filterConfig("")
    }

    /** Substring LIKE, not regex: filtering moved into SQL. */
    private fun filterConfig(text: String) {
        if (text == state.searchQuery) return
        setState { copy(searchQuery = text) }
        query.value = text
    }

    private fun selectServer(guid: String) {
        val previous = serverSelectionWriteJob
        if (guid == state.selectedGuid && previous?.isActive != true) return
        serverSelectionWriteJob = launch {
            val accepted = withContext(NonCancellable) {
                previous?.join()
                repo.setSelectedGuid(guid)
            }
            refreshSelection()
            if (!accepted) return@launch toastError()
            if (state.isRunning && state.selectedGuid == guid) restartCore()
        }
    }

    private fun moveServer(action: MainAction.MoveServer) = launch(onError = {}) {
        withContext(NonCancellable) {
            repo.moveServer(action.groupId, query.value, action.movedGuid, action.toIndex)
        }
    }

    private fun removeServer(guid: String) {
        if (guid == state.selectedGuid) {
            toast(R.string.toast_action_not_allowed)
            return
        }
        launch(loading = true) {
            repo.removeServers(listOf(guid))
            refreshSelection()
            toastSuccess()
        }
    }

    private fun removeAllServers() = launch(loading = true) {
        val scope = state
        val count = if (scope.isUnfilteredAllGroups) {
            repo.removeAllServers()
        } else {
            repo.removeServers(repo.guidsInScope(scope.selectedGroupId, scope.searchQuery))
        }
        refreshSelection()
        toast(BaseText.of(R.string.title_del_config_count, count))
    }

    private fun removeDuplicateServers() = launch(loading = true) {
        val count = repo.removeDuplicateServers(state.selectedGroupId, state.searchQuery)
        refreshSelection()
        toast(BaseText.of(R.string.title_del_duplicate_config_count, count))
    }

    private fun removeInvalidServers() = launch(loading = true) {
        val count = repo.removeInvalidServers(state.selectedGroupId, state.searchQuery)
        refreshSelection()
        toast(BaseText.of(R.string.title_del_config_count, count))
    }

    /** Deletions can repoint SELECTED_SERVER inside the DAO transaction. */
    private fun refreshSelection() = setState { copy(selectedGuid = repo.selectedGuid()) }

    private fun sortByTestResults() = launch(loading = true) {
        val groupId = state.selectedGroupId
        repo.sortByTestResults(if (groupId.isEmpty()) emptyList() else listOf(groupId))
        if (state.groups.any { it.id == groupId }) {
            // Start the sorted page at index 0 instead of refreshing around the old paging anchor.
            synchronized(pagerLock) { pagers.remove(groupId)?.scope?.cancel() }
            platform(MainEvent.ScrollToTop(groupId))
        }
        toastSuccess()
    }

    private fun exportAll() = launch(loading = true) {
        val guids = repo.guidsInScope(state.selectedGroupId, state.searchQuery)
        val count = repo.exportToClipboard(guids)
        if (count > 0) toast(BaseText.of(R.string.title_export_config_count, count)) else toastError()
    }

    private suspend fun importBatchConfig(configText: String) {
        if (configText.isBlank()) {
            toastError()
            return
        }
        showImportResult(repo.importBatchConfig(configText, state.selectedGroupId))
    }

    private fun showImportResult(result: Pair<Int, Int>) {
        val (count, countSub) = result
        when {
            count > 0 -> toast(BaseText.of(R.string.title_import_config_count, count))
            // The subscription row was imported successfully; its first fetch may still fail and
            // remains retryable from the subscription screen, so report the durable import here.
            countSub > 0 -> toastSuccess(R.string.import_subscription_success)
            else -> toastError()
        }
    }

    private var subscriptionUpdateJob: Job? = null

    private fun confirmUpdateOptions(groupId: String) {
        if (subscriptionUpdateJob?.isActive == true) return
        val options = state.updateOptions
        subscriptionUpdateJob = launch(loading = true) {
            withContext(NonCancellable) { subRepo.saveUpdateOptions(options) }
            platform(MainEvent.CloseUpdateOptions)
            if (!options.updateSubscription) return@launch
            if (options.autoTestAfterUpdate) {
                val targets = groupId.takeIf { it.isNotEmpty() }?.let(::listOf).orEmpty()
                if (subRepo.updateInBackground(subIds = targets)) {
                    toast(R.string.subscription_updater_job_tips)
                } else {
                    toastError()
                }
            } else {
                performSubscriptionUpdate(groupId)
            }
        }
    }

    private fun updateSubscriptions() {
        if (subscriptionUpdateJob?.isActive == true) return
        val groupId = state.selectedGroupId
        subscriptionUpdateJob = launch(loading = true) {
            performSubscriptionUpdate(groupId)
        }
    }

    private suspend fun performSubscriptionUpdate(groupId: String) {
        val result = repo.updateSubscriptions(groupId)
        val total = result.successCount + result.failureCount + result.skipCount
        when {
            total == 0 -> toast(R.string.title_update_subscription_no_subscription)
            result.successCount > 0 && result.failureCount + result.skipCount == 0 ->
                toast(BaseText.of(R.string.title_update_config_count, result.configCount))
            else -> toast(
                BaseText.of(
                    R.string.title_update_subscription_result,
                    result.configCount, result.successCount, result.failureCount, result.skipCount
                )
            )
        }
        refreshSelection()
    }

    private fun testAll(onlyTcp: Boolean) {
        val groupId = state.selectedGroupId
        val searchQuery = state.searchQuery
        batchTestId?.let(::stopBatch)
        val stopJob = batchStopJob
        val requestId = newRequestId()
        batchTestId = requestId
        batchGroupId = groupId
        setState { copy(isTesting = true, status = MainStatus.Testing) }
        batchStartJob = launch(onError = { releaseBatch(requestId) }) {
            stopJob?.join()
            val targets = repo.guidsInScope(groupId, searchQuery)
            if (targets.isEmpty()) {
                releaseBatch(requestId)
                return@launch
            }
            repo.clearTestResults(targets)
            if (batchTestId != requestId) return@launch
            // An explicit guid list is only needed when the visible set is narrower than the group.
            val guids = if (searchQuery.isNotEmpty()) targets else emptyList()
            repo.startBatchTest(requestId, groupId, guids, onlyTcp)
        }
    }

    private fun onBatchProgress(requestId: String, progress: String) {
        if (requestId != batchTestId) return
        setState { copy(status = MainStatus.TestProgress(progress)) }
    }

    private fun cancelTesting() {
        currentTestId = null
        val requestId = batchTestId ?: return
        releaseBatch(requestId)
        stopBatch(requestId)
    }

    private fun stopBatch(requestId: String) {
        val startJob = batchStartJob
        batchStartJob = null
        startJob?.cancel()
        val previousStop = batchStopJob
        batchStopJob = launch(onError = {}) {
            withContext(NonCancellable) {
                previousStop?.join()
                startJob?.join()
                repo.cancelBatchTest(requestId)
            }
        }
    }

    private fun releaseBatch(requestId: String?): Boolean {
        if (requestId == null || requestId != batchTestId) return false
        batchTestId = null
        batchGroupId = null
        setState { copy(isTesting = false) }
        applyIdleStatus()
        return true
    }

    /**
     * Restores by stable row identity, not by the selected server. Capture the request's filter:
     * a later Search action must not change the meaning of an in-flight viewport lookup.
     */
    private fun restoreScrollAnchor(action: MainAction.RestoreScrollAnchor) {
        scrollAnchorJobs.remove(action.requestId)?.cancel()
        val job = launch {
            try {
                val index = repo.indexOf(action.groupId, action.query, action.guid)
                platform(MainEvent.ScrollAnchorResolved(action.requestId, index))
            } catch (e: CancellationException) {
                throw e // Cancellation must not produce a scroll event.
            } catch (e: Throwable) {
                platform(MainEvent.ScrollAnchorResolved(action.requestId, null))
            }
        }
        scrollAnchorJobs[action.requestId] = job
        job.invokeOnCompletion { scrollAnchorJobs.remove(action.requestId, job) }
    }

    /** The row index comes from SQL and honours the active search term. */
    private fun locateSelectedServer() = launch(onError = {}) {
        val guid = repo.selectedGuid() ?: return@launch
        val groups = state.groups
        if (groups.isEmpty()) return@launch
        val ownerId = repo.subscriptionIdOf(guid)
        val groupId = groups.firstOrNull { it.id.isNotEmpty() && it.id == ownerId }?.id
            ?: groups.firstOrNull { it.id.isEmpty() }?.id
            ?: return@launch toastError()
        val index = repo.indexOf(groupId, state.searchQuery, guid) ?: return@launch toastError()
        platform(MainEvent.LocateProfile(LocateTarget(groupId = groupId, index = index)))
    }

    override fun onCleared() {
        currentTestId = null
        autoUpdateCheckJob?.cancel()
        autoUpdateCheckJob = null
        batchTestId = null
        batchGroupId = null
        batchStartJob?.cancel()
        batchStartJob = null
        batchStopJob = null
        serverSelectionWriteJob?.cancel()
        serverSelectionWriteJob = null
        groupSelectionWriteJob?.cancel()
        groupSelectionWriteJob = null
        scrollPositionsWriteJob = null
        scrollAnchorJobs.values.forEach { it.cancel() }
        scrollAnchorJobs.clear()
        // Every CachedPager scope is a child of viewModelScope's Job, which ViewModel.clear()
        // has already cancelled by the time onCleared() runs; clear() also cancels each scope.
        synchronized(pagerLock) { pagers.clear() }
        super.onCleared()
    }
}
