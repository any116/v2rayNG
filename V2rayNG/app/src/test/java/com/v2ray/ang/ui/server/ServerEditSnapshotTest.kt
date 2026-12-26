package com.v2ray.ang.ui.server

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.repository.ServerRepository
import com.v2ray.ang.data.repository.toProfileItem
import com.v2ray.ang.data.repository.toServerFormData
import com.v2ray.ang.dto.profile.ProfileMultiplexData
import com.v2ray.ang.dto.profile.ServerEditData
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseEvent
import com.v2ray.ang.ui.base.BaseResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock


private fun serverEditData(
    profile: ProfileItem?,
    isSelected: Boolean = false,
    rawContent: String = "",
    multiplexDefaultEnabled: Boolean = false,
    multiplexDefaults: ProfileMultiplexData = ProfileMultiplexData(
        AppConfig.MUX_MAX_INNER_CONNS_DEFAULT,
        AppConfig.MUX_MAX_INNER_CONNS_DEFAULT
    )
): ServerEditData = ServerEditData(
    profile = profile?.toServerFormData(),
    configType = profile?.configType ?: EConfigType.VMESS,
    isSelected = isSelected,
    rawContent = rawContent,
    multiplexDefaultEnabled = multiplexDefaultEnabled,
    multiplexDefaults = multiplexDefaults
)

@OptIn(ExperimentalCoroutinesApi::class)
class ServerEditSnapshotTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterEach
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun loadedAppDefaultsReachEditorOptionsWithoutChangingNodeInheritance() = runTest(dispatcher) {
        val defaults = ProfileMultiplexData(16, 0, "allow")
        val repo = FakeRepository(dispatcher).apply {
            loadBlock = {
                ServerEditData(
                    profile = profile(),
                    multiplexDefaultEnabled = true,
                    multiplexDefaults = defaults
                )
            }
        }
        val vm = viewModel(repo)
        runCurrent()

        assertTrue(vm.uiState.value.options.multiplexDefaultEnabled)
        assertEquals(defaults, vm.uiState.value.options.multiplexDefaults)
        assertEquals("default", vm.uiState.value.initialForm?.multiplexMode)
        assertEquals("8", vm.uiState.value.initialForm?.multiplexMaxInnerConns)
    }

    @Test
    fun pendingLoadPublishesNoEmptyFormAndRestoredDraftWinsAfterMetadataArrives() = runTest(dispatcher) {
        val load = CompletableDeferred<ServerEditData>()
        val repo = FakeRepository(dispatcher).apply { loadBlock = { load.await() } }
        val vm = viewModel(repo)
        val editor = ServerEditorState().apply { initialize(validForm, "restored raw") }
        editor[ServerField.ADDRESS].setTextAndPlaceCursorAtEnd("restored address")
        val restoredSnapshot = editor.snapshot()

        assertFalse(vm.uiState.value.isLoaded)
        assertNull(vm.uiState.value.initialForm)
        runCurrent()
        load.complete(serverEditData(profile = profile(), rawContent = "database raw"))
        runCurrent()
        val loaded = vm.uiState.value

        assertTrue(loaded.isLoaded)
        assertFalse(editor.initialize(checkNotNull(loaded.initialForm), loaded.initialRawContent))
        assertEquals(restoredSnapshot, editor.snapshot())
    }

    @Test
    fun acceptedSaveCapturesItsActionWhileAwaitingLoadAndRejectsASecondMutation() = runTest(dispatcher) {
        val loadedProfile = profile().apply { subscriptionId = "loaded-subscription" }
        val load = CompletableDeferred<ServerEditData>()
        val repo = FakeRepository(dispatcher).apply {
            originalProfile = loadedProfile
            loadBlock = { load.await() }
        }
        val vm = viewModel(repo)
        val editor = ServerEditorState().apply { initialize(validForm, "first raw") }
        val first = editor.snapshot()
        val events = mutableListOf<BaseEvent>()
        backgroundScope.launch { vm.events.collect { events += it } }

        vm.onAction(ServerAction.Save(first.form, first.rawContent))
        editor[ServerField.REMARKS].setTextAndPlaceCursorAtEnd("second save")
        editor[ServerField.ADDRESS].setTextAndPlaceCursorAtEnd("later address")
        editor.rawContent.setTextAndPlaceCursorAtEnd("later raw")
        val second = editor.snapshot()
        vm.onAction(ServerAction.Save(second.form, second.rawContent))
        runCurrent()
        assertTrue(repo.saved.isEmpty())

        load.complete(serverEditData(profile = loadedProfile))
        runCurrent()

        val saved = repo.saved.single()
        assertEquals(first.form.remarks, saved.profile.remarks)
        assertEquals(first.form.address, saved.profile.server)
        assertEquals("loaded-subscription", saved.profile.subscriptionId)
        assertNull(saved.raw)
        assertTrue(events.any { it is BaseEvent.Finish && it.result is BaseResult.Saved })
        assertEquals("second save", editor.snapshot().form.remarks)
    }

    @Test
    fun validationReadsTheActionSnapshotInsteadOfTheLoadedInitialForm() = runTest(dispatcher) {
        val repo = FakeRepository(dispatcher).apply {
            loadBlock = { serverEditData(profile = validForm.toProfileItem(profile(), EConfigType.VMESS)) }
        }
        val vm = viewModel(repo)
        runCurrent()

        vm.onAction(ServerAction.Save(validForm.copy(address = "", password = ""), ""))
        runCurrent()

        assertTrue(repo.saved.isEmpty())
        assertEquals(setOf(ServerField.ADDRESS, ServerField.PASSWORD), vm.uiState.value.fieldErrors.keys)
        assertEquals(validForm.address, vm.uiState.value.initialForm?.address)

        vm.onAction(ServerAction.Save(validForm.copy(address = "new.example.com"), ""))
        runCurrent()
        assertEquals("new.example.com", repo.saved.single().profile.server)
        assertTrue(vm.uiState.value.fieldErrors.isEmpty())
        assertEquals(validForm.address, vm.uiState.value.initialForm?.address)
    }

    @Test
    fun customSaveUsesCurrentRemarksAndRawSnapshotWithoutDebounce() = runTest(dispatcher) {
        val repo = FakeRepository(dispatcher).apply {
            loadBlock = { serverEditData(profile = profile(EConfigType.CUSTOM), rawContent = "old raw") }
        }
        val vm = viewModel(repo, EConfigType.CUSTOM)
        runCurrent()
        val editor = ServerEditorState().apply {
            initialize(checkNotNull(vm.uiState.value.initialForm), vm.uiState.value.initialRawContent)
        }
        editor[ServerField.REMARKS].setTextAndPlaceCursorAtEnd("latest custom")
        editor.rawContent.setTextAndPlaceCursorAtEnd("{\"latest\":true}")
        val snapshot = editor.snapshot()

        vm.onAction(ServerAction.Save(snapshot.form, snapshot.rawContent))
        editor.rawContent.setTextAndPlaceCursorAtEnd("edited after save")
        runCurrent()

        assertEquals(listOf("{\"latest\":true}"), repo.parsed)
        assertEquals("{\"latest\":true}", repo.saved.single().raw)
        assertEquals("latest custom", repo.saved.single().profile.remarks)
        assertEquals("old raw", vm.uiState.value.initialRawContent)
    }

    @Test
    fun policyGroupSaveUsesSnapshotIdsFlagsAndFilter() = runTest(dispatcher) {
        val repo = FakeRepository(dispatcher).apply {
            loadBlock = { serverEditData(profile = profile(EConfigType.POLICYGROUP)) }
        }
        val vm = viewModel(repo, EConfigType.POLICYGROUP)
        runCurrent()
        val form = validForm.copy(
            groupType = "1",
            groupSubId = "subscription-id",
            groupFilter = " latest filter ",
            groupTestOutbounds = false,
            groupFallbackTag = "fallback-tag"
        )

        vm.onAction(ServerAction.Save(form, ""))
        runCurrent()

        val saved = repo.saved.single().profile
        assertEquals("1", saved.policyGroupType)
        assertEquals("subscription-id", saved.policyGroupSubscriptionId)
        assertEquals("latest filter", saved.policyGroupFilter)
        assertEquals(false, saved.policyGroupTestOutbounds)
        assertEquals("fallback-tag", saved.policyGroupFallbackTag)
    }

    @Test
    fun proxyChainSaveUsesCurrentDraftOrderAndValidatesItsMembers() = runTest(dispatcher) {
        val repo = FakeRepository(dispatcher).apply {
            loadBlock = { serverEditData(profile = profile(EConfigType.PROXYCHAIN)) }
        }
        val vm = viewModel(repo, EConfigType.PROXYCHAIN)
        runCurrent()
        val editor = ServerEditorState().apply {
            initialize(validForm.copy(chainMembers = listOf(ChainMember("a", "one"), ChainMember("b", "two"))), "")
        }
        editor.chainMembers.last().remarks.setTextAndPlaceCursorAtEnd("latest two")
        editor.moveChainMember("b", "a")
        val snapshot = editor.snapshot()

        vm.onAction(ServerAction.Save(snapshot.form, snapshot.rawContent))
        editor.removeChainMember("b")
        runCurrent()

        assertEquals(listOf("latest two", "one"), repo.lookedUp)
        assertEquals("latest two,one", repo.saved.single().profile.proxyChainProfiles)
        assertEquals("latest two -> one", repo.saved.single().profile.description)
    }

    @Test
    fun proxyChainRejectsMembersThatCannotRoundTripThroughTheStoredList() = runTest(dispatcher) {
        val repo = FakeRepository(dispatcher).apply {
            loadBlock = { serverEditData(profile = profile(EConfigType.PROXYCHAIN)) }
        }
        val vm = viewModel(repo, EConfigType.PROXYCHAIN)
        runCurrent()

        val form = validForm.copy(chainMembers = listOf(ChainMember(remarks = "one,two"), ChainMember(remarks = "three")))
        vm.onAction(ServerAction.Save(form, ""))
        runCurrent()

        assertTrue(repo.saved.isEmpty())
    }

    @Test
    fun selectedProfileCannotBeDeletedWhileTheServiceIsStopped() = runTest(dispatcher) {
        val repo = FakeRepository(dispatcher).apply {
            loadBlock = { serverEditData(profile = profile(), isSelected = true) }
        }
        val vm = viewModel(repo)
        runCurrent()

        val loaded = vm.uiState.value
        assertTrue(loaded.isLoaded)
        assertFalse(loaded.isRunning)
        assertFalse(loaded.header.canDelete)
        assertTrue(loaded.copy(isSelected = false).header.canDelete)
    }

    @Test
    fun certificateRequestUsesSnapshotAndItsFieldResultPreservesNewerEdits() = runTest(dispatcher) {
        val result = CompletableDeferred<String?>()
        val repo = FakeRepository(dispatcher).apply { certificateBlock = { result.await() } }
        val vm = viewModel(repo)
        runCurrent()
        val initial = vm.uiState.value.initialForm
        val editor = ServerEditorState().apply { initialize(validForm.copy(streamSecurity = AppConfig.TLS), "") }
        val events = mutableListOf<ServerEvent.CertificateFetched>()
        backgroundScope.launch {
            vm.events.collect { event ->
                if (event is ServerEvent.CertificateFetched) {
                    events += event
                    editor.applyCertificate(event)
                }
            }
        }
        val snapshot = editor.snapshot()

        vm.onAction(ServerAction.FetchCertificate(snapshot.form))
        runCurrent()
        assertTrue(vm.uiState.value.isFetchingCert)
        assertEquals(snapshot.form.address, repo.certificateRequests.single().server)
        assertEquals(AppConfig.TLS, repo.certificateRequests.single().security)
        editor[ServerField.PASSWORD].setTextAndPlaceCursorAtEnd("new password")
        editor.allowInsecure = true
        editor.addChainMember()
        val beforeResponse = editor.snapshot()
        result.complete("sha256-result")
        runCurrent()

        assertEquals(
            listOf(ServerEvent.CertificateFetched("sha256-result", ServerCertificateInputs.from(snapshot.form))),
            events
        )
        assertEquals(beforeResponse.form.copy(pinnedCA256 = "sha256-result"), editor.snapshot().form)
        assertEquals(initial, vm.uiState.value.initialForm)
        assertFalse(vm.uiState.value.isFetchingCert)
    }

    @Test
    fun certificateValidationUsesCurrentTransportAndAddress() = runTest(dispatcher) {
        val repo = FakeRepository(dispatcher)
        val vm = viewModel(repo)
        runCurrent()

        vm.onAction(ServerAction.FetchCertificate(validForm.copy(streamSecurity = "")))
        runCurrent()
        assertTrue(repo.certificateRequests.isEmpty())
        vm.onAction(ServerAction.FetchCertificate(validForm.copy(streamSecurity = AppConfig.TLS, address = "")))
        runCurrent()

        assertTrue(repo.certificateRequests.isEmpty())
        assertTrue(ServerField.ADDRESS in vm.uiState.value.fieldErrors)
        assertFalse(vm.uiState.value.isFetchingCert)
    }

    @Test
    fun missingExistingProfileNeverBecomesReadyOrSavesASnapshot() = runTest(dispatcher) {
        val repo = FakeRepository(dispatcher).apply { loadBlock = { serverEditData(profile = null) } }
        val vm = viewModel(repo)
        runCurrent()

        vm.onAction(ServerAction.Save(validForm, ""))
        runCurrent()

        assertFalse(vm.uiState.value.isLoaded)
        assertNull(vm.uiState.value.initialForm)
        assertTrue(repo.saved.isEmpty())
    }

    @Test
    fun recreatedViewModelStartsDropdownFiltersFreshWithoutChangingInitialForm() = runTest(dispatcher) {
        val handle = SavedStateHandle(mapOf(AppRoute.EXTRA_GUID to "guid"))
        val repo = FakeRepository(dispatcher)
        val first = ServerEditViewModel(handle, repo).also { store.put("first", it) }
        runCurrent()
        val seed = first.uiState.value.initialForm
        first.slices.onTagQueryChange("tag filter")

        val recreated = ServerEditViewModel(handle, repo).also { store.put("restored", it) }
        runCurrent()

        assertEquals("", recreated.slices.tagQuery.value)
        assertEquals(seed, first.uiState.value.initialForm)
        assertTrue(repo.saved.isEmpty())
    }

    private fun viewModel(repo: FakeRepository, type: EConfigType = EConfigType.VMESS): ServerEditViewModel =
        ServerEditViewModel(
            SavedStateHandle(mapOf(AppRoute.EXTRA_TYPE to type.value, AppRoute.EXTRA_GUID to "guid")),
            repo
        ).also { store.put("server", it) }

    private class FakeRepository(io: CoroutineDispatcher) : ServerRepository(mock(), mock(), mock(), mock(), io) {
        var loadBlock: suspend () -> ServerEditData = { serverEditData(profile = profile()) }
        var certificateBlock: suspend () -> String? = { "sha256" }
        var originalProfile: ProfileItem? = null
        val saved = mutableListOf<SavedProfile>()
        val parsed = mutableListOf<String>()
        val lookedUp = mutableListOf<String>()
        val certificateRequests = mutableListOf<ProfileItem>()

        override suspend fun loadEdit(guid: String, fallbackType: EConfigType): ServerEditData = loadBlock()

        override suspend fun saveStandardProfile(
            guid: String,
            subscriptionId: String,
            configType: EConfigType,
            form: ServerForm
        ): String {
            val profile = form.toProfileItem(originalProfile ?: profile(configType), configType)
            if (profile.subscriptionId.isEmpty()) profile.subscriptionId = subscriptionId
            saved += SavedProfile(profile, null)
            return guid
        }

        override suspend fun saveCustomProfile(
            guid: String,
            subscriptionId: String,
            configType: EConfigType,
            remarks: String,
            content: String
        ): String {
            parsed += content
            val parsedProfile = profile(configType)
            val profile = (originalProfile ?: profile(configType)).copy(
                remarks = remarks,
                server = parsedProfile.server,
                serverPort = parsedProfile.serverPort
            )
            if (profile.subscriptionId.isEmpty()) profile.subscriptionId = subscriptionId
            saved += SavedProfile(profile, content)
            return guid
        }

        override suspend fun savePolicyGroupProfile(
            guid: String,
            subscriptionId: String,
            remarks: String,
            typeIndex: Int,
            groupSubscriptionId: String,
            filter: String,
            testOutbounds: Boolean,
            fallbackTag: String
        ): String {
            val profile = (originalProfile ?: profile(EConfigType.POLICYGROUP)).copy(
                remarks = remarks.trim(),
                policyGroupFilter = filter.trim(),
                policyGroupType = typeIndex.toString(),
                policyGroupSubscriptionId = groupSubscriptionId,
                policyGroupTestOutbounds = testOutbounds,
                policyGroupFallbackTag = fallbackTag.trim().takeIf(String::isNotEmpty),
                description = buildPolicyGroupDescription(typeIndex, groupSubscriptionId, filter.trim())
            )
            if (profile.subscriptionId.isEmpty()) profile.subscriptionId = subscriptionId
            saved += SavedProfile(profile, null)
            return guid
        }

        override suspend fun invalidProxyChainMembers(remarks: List<String>): List<String> = remarks.filter { name ->
            val found = findProfileByRemarks(name)
            found == null || found.configType.isComplex
        }

        override suspend fun saveProxyChainProfile(
            guid: String,
            subscriptionId: String,
            remarks: String,
            members: List<String>
        ): String {
            val normalized = members.map(String::trim)
            val profile = (originalProfile ?: profile(EConfigType.PROXYCHAIN)).copy(
                remarks = remarks.trim(),
                proxyChainProfiles = normalized.joinToString(","),
                description = normalized.joinToString(" -> ")
            )
            if (profile.subscriptionId.isEmpty()) profile.subscriptionId = subscriptionId
            saved += SavedProfile(profile, null)
            return guid
        }

        override suspend fun buildPolicyGroupDescription(typeIndex: Int, subId: String, filter: String): String =
            "$typeIndex|$subId|$filter"

        override suspend fun findProfileByRemarks(remarks: String): ProfileItem? {
            lookedUp += remarks
            return profile()
        }

        override suspend fun fetchCertSha256(
            guid: String,
            configType: EConfigType,
            form: ServerForm
        ): String? {
            certificateRequests += form.toProfileItem(originalProfile ?: profile(configType), configType)
            return certificateBlock()
        }
    }

    private data class SavedProfile(val profile: ProfileItem, val raw: String?)

    private companion object {
        val validForm = ServerForm(remarks = "snapshot", address = "snapshot.example.com", password = "password")

        fun profile(type: EConfigType = EConfigType.VMESS): ProfileItem = ProfileItem(
            guid = "guid",
            configType = type,
            remarks = "database remarks",
            server = "database.example.com"
        )
    }
}
