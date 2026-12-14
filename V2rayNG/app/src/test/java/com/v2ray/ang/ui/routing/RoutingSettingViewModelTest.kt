package com.v2ray.ang.ui.routing

import androidx.lifecycle.ViewModelStore
import com.v2ray.ang.data.repository.RoutingRepository
import com.v2ray.ang.dto.routing.RoutingRuleRow
import com.v2ray.ang.enums.routing.RoutingType
import com.v2ray.ang.ui.base.BaseEvent
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.components.ToastType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class RoutingSettingViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val first = RoutingRuleRow("first", "First", "", "direct", locked = false, enabled = true)
    private val second = RoutingRuleRow("second", "Second", "", "proxy", locked = false, enabled = true)
    private val repo = mock<RoutingRepository> {
        on { getDomainStrategy() } doReturn "AsIs"
        on { loadRuleRows() } doReturn listOf(first, second)
    }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun aFailedLoadDoesNotAllowUnconfirmedImport() = runTest(dispatcher) {
        whenever(repo.loadRuleRows()).doSuspendableAnswer { error("read failed") }
        val vm = viewModel()
        runCurrent()
        vm.events.first()

        vm.onAction(RoutingAction.PresetSelected(RoutingType.WHITE))
        runCurrent()

        assertEquals(
            RoutingEvent.ShowDialog(RoutingDialog.ConfirmImport(PendingImport.Preset(RoutingType.WHITE))),
            vm.events.first()
        )
        verify(repo, never()).importPresets(RoutingType.WHITE, onlyIfEmpty = true)
        verify(repo, never()).importPresets(RoutingType.WHITE, onlyIfEmpty = false)
    }

    @Test
    fun onlyALoadedEmptyListUsesTheGuardedImport() = runTest(dispatcher) {
        val loaded = CompletableDeferred<List<RoutingRuleRow>>()
        whenever(repo.loadRuleRows()).doSuspendableAnswer { loaded.await() }
        whenever(repo.importPresets(RoutingType.WHITE, onlyIfEmpty = true)).thenReturn(true)
        val vm = viewModel()
        val action = RoutingAction.PresetSelected(RoutingType.WHITE)

        vm.onAction(action)
        runCurrent()
        verify(repo, never()).importPresets(RoutingType.WHITE, onlyIfEmpty = true)

        loaded.complete(emptyList())
        runCurrent()
        vm.onAction(action)
        runCurrent()

        verify(repo).importPresets(RoutingType.WHITE, onlyIfEmpty = true)
        assertEquals(ToastType.SUCCESS, (vm.events.first() as BaseEvent.Message).message.type)
    }

    @Test
    fun failedToggleDoesNotUndoCommittedOrdering() = runTest(dispatcher) {
        val vm = viewModel()
        runCurrent()

        vm.onAction(RoutingAction.MoveRule(second.id, first.id))
        vm.onAction(RoutingAction.ToggleRule(second.id, false))
        runCurrent()

        verify(repo).saveOrder(listOf(second.id, first.id))
        verify(repo).setRuleEnabled(second.id, false)
        assertEquals(listOf(second, first), vm.uiState.value.rules)
        assertEquals(ToastType.ERROR, (vm.events.first() as BaseEvent.Message).message.type)
    }

    @Test
    fun failedStrategyChangeRestoresPersistedSelectionAndDoesNotRequestRestart() = runTest(dispatcher) {
        whenever(repo.setDomainStrategy("IPOnDemand")).doSuspendableAnswer { error("write failed") }
        val vm = viewModel()
        runCurrent()

        vm.onAction(RoutingAction.SelectDomainStrategy("IPOnDemand"))
        runCurrent()
        assertEquals("AsIs", vm.uiState.value.domainStrategy)
        assertEquals(ToastType.ERROR, (vm.events.first() as BaseEvent.Message).message.type)

        vm.onAction(RoutingAction.Back)
        runCurrent()
        assertEquals(BaseEvent.Finish(BaseResult.Cancelled), vm.events.first())
    }

    @Test
    fun backWaitsForConfirmedImportAndRestartsEvenWhenReloadFails() = runTest(dispatcher) {
        val imported = CompletableDeferred<Boolean>()
        whenever(repo.importPresets(RoutingType.WHITE, onlyIfEmpty = false)).doSuspendableAnswer { imported.await() }
        val vm = viewModel()
        runCurrent()

        val action = RoutingAction.ConfirmImport(PendingImport.Preset(RoutingType.WHITE))
        vm.onAction(action)
        vm.onAction(action)
        vm.onAction(RoutingAction.Back)
        runCurrent()
        assertNull(withTimeoutOrNull(1) { vm.events.first() })

        whenever(repo.loadRuleRows()).doSuspendableAnswer { error("reload failed") }
        imported.complete(true)
        runCurrent()

        assertEquals(ToastType.ERROR, (vm.events.first() as BaseEvent.Message).message.type)
        assertEquals(BaseEvent.Finish(BaseResult.Changed(restartService = true, refreshList = false)), vm.events.first())
        verify(repo).importPresets(RoutingType.WHITE, onlyIfEmpty = false)
    }

    private fun viewModel(): RoutingSettingViewModel = RoutingSettingViewModel(repo).also { store.put("routing", it) }
}
