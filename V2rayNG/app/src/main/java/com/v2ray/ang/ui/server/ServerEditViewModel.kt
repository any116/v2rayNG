package com.v2ray.ang.ui.server

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import androidx.paging.cachedIn
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.isComplexType
import com.v2ray.ang.data.repository.ServerRepository
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseEditViewModel
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseText
import com.v2ray.ang.ui.components.ToastType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class ServerEditViewModel @Inject constructor(
    handle: SavedStateHandle,
    private val repository: ServerRepository
) : BaseEditViewModel<ServerUiState, ServerAction>(initialState(handle)) {

    /** Route arguments travel through the type-safe route, never through hand-typed keys. */
    private val route = handle.toRoute<AppRoute.ServerEdit>()

    private val subscriptionId: String = route.subscriptionId

    val documentKey: String = if (state.guid.isNotEmpty()) {
        "profile:${state.guid}"
    } else {
        "new:${state.configType.value}"
    }

    val header: StateFlow<ServerHeader> = uiState
        .map { it.header }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), state.header)

    // Dropdown filters are transient interaction state, not business data or an editor draft.
    private val tagQuery = MutableStateFlow("")

    private data class ChainSlice(
        val scope: CoroutineScope,
        val slice: ChainMemberSlice
    )

    private val chainSliceLock = Any()
    private val chainSlices = LinkedHashMap<String, ChainSlice>()

    @OptIn(ExperimentalCoroutinesApi::class)
    val slices = ServerSlices(
        fallbackTags = tagQuery
            .flatMapLatest { repository.fallbackTagPager(it) }
            .cachedIn(viewModelScope),
        tagQuery = tagQuery.asStateFlow(),
        onTagQueryChange = { query ->
            tagQuery.value = query
        },
        chainSlice = ::chainSlice,
        retainChainSlices = ::retainChainSlices
    )

    private var initialProfile: ProfileItem = ProfileItem.create(state.configType)
    private var loadFailed = false
    private var loadJob: Job? = null

    init {
        loadJob = load()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun chainSlice(memberId: String): ChainMemberSlice = synchronized(chainSliceLock) {
        chainSlices.getOrPut(memberId) {
            val scope = CoroutineScope(
                SupervisorJob(viewModelScope.coroutineContext[Job]) + Dispatchers.Default
            )
            val query = MutableStateFlow("")
            ChainSlice(
                scope = scope,
                slice = ChainMemberSlice(
                    candidates = query
                        .flatMapLatest { repository.chainCandidatePager(it) }
                        .cachedIn(scope),
                    query = query.asStateFlow(),
                    onQueryChange = { query.value = it }
                )
            )
        }.slice
    }

    private fun retainChainSlices(validIds: Set<String>) = synchronized(chainSliceLock) {
        val iterator = chainSlices.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in validIds) {
                entry.value.scope.cancel()
                iterator.remove()
            }
        }
    }

    private fun load(): Job = launch(onError = { loadFailed = true; toastError() }) {
        val guid = state.guid
        val data = repository.loadEdit(guid, state.configType)

        if (guid.isNotEmpty() && data.profile == null) {
            loadFailed = true
            toastError(R.string.toast_failure)
            return@launch
        }

        val configType = data.profile?.configType ?: state.configType
        initialProfile = data.profile ?: ProfileItem.create(configType)

        val options = ServerOptions(
            subscriptions = if (configType == EConfigType.POLICYGROUP) data.subscriptions else emptyList(),
            multiplexDefaultEnabled = data.multiplexDefaultEnabled,
            multiplexDefaults = data.multiplexDefaults
        )
        val form = if (data.profile == null) {
            ServerForm(streamSecurity = if (configType == EConfigType.MASQUE) AppConfig.TLS else "")
        } else {
            ServerForm.from(data.profile)
        }
        val rawContent = if (
            configType == EConfigType.CUSTOM || configType == EConfigType.CUSTOM_OUTBOUND
        ) data.rawContent else ""

        setState {
            copy(
                configType = configType,
                isRunning = isRunning && data.isSelected,
                isSelected = data.isSelected,
                initialForm = form,
                isLoaded = true,
                options = options,
                initialRawContent = rawContent
            )
        }
    }

    override fun onAction(action: ServerAction) {
        when (action) {
            is ServerAction.Save -> save { saveSnapshot(action.form, action.rawContent) }
            ServerAction.Back -> cancel()
            ServerAction.DeleteClicked -> platform(ServerEvent.ConfirmDeleteProfile)
            ServerAction.ConfirmDeleteProfile -> delete()
            is ServerAction.FetchCertificate -> fetchCertificate(action.form)
            ServerAction.CertificateApplied -> toastSuccess(R.string.toast_fetch_cert_sha256_success)
        }
    }

    private fun fetchCertificate(snapshot: ServerForm) {
        if (state.isFetchingCert) return
        setState { copy(isFetchingCert = true) }
        launch(onError = { toastError(R.string.toast_fetch_cert_sha256_failed) }) {
            try {
                if (!awaitLoad()) return@launch
                if (state.configType != EConfigType.HYSTERIA2 && snapshot.streamSecurity != AppConfig.TLS) {
                    toastError(R.string.toast_fetch_cert_sha256_failed)
                    return@launch
                }
                if (snapshot.address.isBlank()) {
                    setState {
                        copy(fieldErrors = fieldErrors + snapshot.validationErrors(
                            mapOf(ServerField.ADDRESS to R.string.server_lab_address)
                        ))
                    }
                    return@launch
                }
                if (state.configType != EConfigType.HYSTERIA2 && (snapshot.port.toIntOrNull() ?: 0) <= 0) {
                    setState {
                        copy(fieldErrors = fieldErrors + snapshot.validationErrors(
                            mapOf(ServerField.PORT to R.string.server_lab_port)
                        ))
                    }
                    return@launch
                }
                setState { copy(fieldErrors = fieldErrors - ServerField.ADDRESS - ServerField.PORT) }
                val inputs = ServerCertificateInputs.from(snapshot)
                val sha256 = repository.fetchCertSha256(
                    snapshot.toProfileItem(initialProfile, state.configType)
                )
                if (sha256.isNullOrBlank()) {
                    toastError(R.string.toast_fetch_cert_sha256_failed)
                } else {
                    platform(ServerEvent.CertificateFetched(sha256, inputs))
                }
            } finally {
                setState { copy(isFetchingCert = false) }
            }
        }
    }

    private suspend fun saveSnapshot(form: ServerForm, rawContent: String): BaseResult? {
        if (!awaitLoad()) return null
        return when (state.configType) {
            EConfigType.CUSTOM, EConfigType.CUSTOM_OUTBOUND -> saveCustom(form, rawContent)
            EConfigType.POLICYGROUP -> savePolicyGroup(form)
            EConfigType.PROXYCHAIN -> saveProxyChain(form)
            else -> saveStandard(form)
        }
    }

    override suspend fun doDelete(): BaseResult? {
        if (!awaitLoad()) return null
        val guid = state.guid
        if (guid.isEmpty() || repository.isSelectedServer(guid)) {
            toastError(R.string.toast_action_not_allowed)
            return null
        }
        repository.removeProfile(guid)
        return BaseResult.Deleted(id = guid)
    }

    private suspend fun saveStandard(form: ServerForm): BaseResult? {
        val configType = state.configType

        val errors = ServerValidator.validateForm(configType, form)
        if (errors.isNotEmpty()) {
            setState { copy(fieldErrors = form.validationErrors(errors)) }
            return null
        }
        if (state.fieldErrors.isNotEmpty()) setState { copy(fieldErrors = emptyMap()) }

        val profile = form.toProfileItem(initialProfile, configType)
        if (configType == EConfigType.HYSTERIA2 && profile.security.isNullOrBlank()) {
            profile.security = AppConfig.TLS
        }
        ServerValidator.validateProfile(configType, profile)?.let { return fail(it) }

        profile.description = repository.generateDescription(profile)
        applySubscriptionId(profile)
        return BaseResult.Saved(
            id = repository.saveProfile(state.guid, profile),
            restartService = state.isRunning
        )
    }

    private suspend fun saveCustom(form: ServerForm, content: String): BaseResult? {
        if (form.remarks.isBlank()) {
            setState {
                copy(fieldErrors = form.validationErrors(mapOf(ServerField.REMARKS to R.string.server_lab_remarks)))
            }
            return null
        }
        if (state.fieldErrors.isNotEmpty()) setState { copy(fieldErrors = emptyMap()) }

        val (parsed, contentToSave) = try {
            if (state.configType == EConfigType.CUSTOM_OUTBOUND) {
                repository.parseCustomOutbound(content)
            } else {
                repository.parseCustomConfig(content) to content
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return fail(BaseText.of(R.string.toast_malformed_json))
        }

        val profile = initialProfile.copy().takeIf { state.isEdit }
            ?: ProfileItem.create(state.configType)
        profile.remarks = form.remarks
        profile.server = parsed.server
        profile.serverPort = parsed.serverPort
        profile.description = repository.generateDescription(profile)
        applySubscriptionId(profile)

        val savedGuid = repository.saveProfile(state.guid, profile, contentToSave)
        return BaseResult.Saved(id = savedGuid, restartService = state.isRunning)
    }

    private suspend fun savePolicyGroup(form: ServerForm): BaseResult? {
        if (form.remarks.isBlank()) {
            setState {
                copy(fieldErrors = form.validationErrors(mapOf(ServerField.REMARKS to R.string.server_lab_remarks)))
            }
            return null
        }
        if (state.fieldErrors.isNotEmpty()) setState { copy(fieldErrors = emptyMap()) }

        val typeIndex = form.groupType.toIntOrNull() ?: 0
        val profile = initialProfile.copy().takeIf { state.isEdit }
            ?: ProfileItem.create(EConfigType.POLICYGROUP)
        profile.remarks = form.remarks.trim()
        profile.policyGroupFilter = form.groupFilter.trim()
        profile.policyGroupType = typeIndex.toString()
        profile.policyGroupSubscriptionId = form.groupSubId
        profile.policyGroupTestOutbounds = form.groupTestOutbounds
        profile.policyGroupFallbackTag = form.groupFallbackTag.trim().takeIf { it.isNotEmpty() }
        profile.description = repository.buildPolicyGroupDescription(
            typeIndex = typeIndex,
            subId = form.groupSubId,
            filter = profile.policyGroupFilter.orEmpty()
        )
        applySubscriptionId(profile)

        return BaseResult.Saved(
            id = repository.saveProfile(state.guid, profile),
            restartService = state.isRunning
        )
    }

    private suspend fun saveProxyChain(form: ServerForm): BaseResult? {
        if (form.remarks.isBlank()) {
            setState {
                copy(fieldErrors = form.validationErrors(mapOf(ServerField.REMARKS to R.string.server_lab_remarks)))
            }
            return null
        }
        if (state.fieldErrors.isNotEmpty()) setState { copy(fieldErrors = emptyMap()) }

        val members = form.chainMembers.map { it.remarks.trim() }
        if (members.any { it.isEmpty() }) {
            return fail(BaseText.of(R.string.server_proxy_chain_members_unselected))
        }
        if (members.size < 2) {
            return fail(BaseText.of(R.string.server_proxy_chain_members_insufficient))
        }
        val invalid = members.filter { remarks ->
            if (',' in remarks) return@filter true
            val profile = repository.findProfileByRemarks(remarks)
            profile == null || profile.configType.isComplexType()
        }
        if (invalid.isNotEmpty()) {
            return fail(
                BaseText.of(
                    R.string.server_proxy_chain_members_invalid,
                    invalid.joinToString(", ")
                )
            )
        }

        val profile = initialProfile.copy().takeIf { state.isEdit }
            ?: ProfileItem.create(EConfigType.PROXYCHAIN)
        profile.remarks = form.remarks.trim()
        profile.proxyChainProfiles = members.joinToString(",")
        profile.description = members.joinToString(" -> ")
        applySubscriptionId(profile)

        return BaseResult.Saved(
            id = repository.saveProfile(state.guid, profile),
            restartService = state.isRunning
        )
    }

    private fun applySubscriptionId(profile: ProfileItem) {
        if (profile.subscriptionId.isEmpty() && subscriptionId.isNotEmpty()) {
            profile.subscriptionId = subscriptionId
        }
    }

    private suspend fun awaitLoad(): Boolean {
        loadJob?.join()
        if (loadFailed) toastError(R.string.toast_failure)
        return !loadFailed
    }

    private fun fail(text: BaseText): BaseResult? {
        toast(text, ToastType.ERROR)
        return null
    }

    companion object {
        private fun initialState(handle: SavedStateHandle): ServerUiState {
            val route = handle.toRoute<AppRoute.ServerEdit>()
            return ServerUiState(
                configType = EConfigType.fromInt(route.configType) ?: EConfigType.VMESS,
                guid = route.guid,
                isRunning = route.isRunning && route.guid.isNotEmpty()
            )
        }
    }

    override fun onCleared() {
        synchronized(chainSliceLock) {
            chainSlices.values.forEach { it.scope.cancel() }
            chainSlices.clear()
        }
        super.onCleared()
    }
}
