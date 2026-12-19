package com.v2ray.ang.ui.perappproxy

import android.util.Log
import androidx.lifecycle.ViewModelStore
import com.v2ray.ang.data.repository.perappproxy.PerAppProxyPreferences
import com.v2ray.ang.data.repository.perappproxy.PerAppProxyRepository
import com.v2ray.ang.dto.AppInfo
import com.v2ray.ang.ui.base.BaseEvent
import com.v2ray.ang.ui.base.BaseResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.mock

@OptIn(ExperimentalCoroutinesApi::class)
class PerAppProxyViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val initial = PerAppProxyPreferences(emptySet(), perAppProxyEnabled = false, bypassMode = false)

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun closingWaitsForTheLastSnapshotAndRejectsFurtherEdits() = runTest(dispatcher) {
        val release = CompletableDeferred<Unit>()
        val writes = mutableListOf<PerAppProxyPreferences>()
        val vm = viewModel { prefs ->
            release.await()
            writes.add(prefs)
        }

        vm.onAction(PerAppProxyAction.ToggleApp("com.example.app"))
        vm.onAction(PerAppProxyAction.PerAppProxyChanged(true))
        vm.onAction(PerAppProxyAction.Back)
        vm.onAction(PerAppProxyAction.BypassModeChanged(true))
        runCurrent()

        assertTrue(vm.uiState.value.isClosing)
        assertFalse(vm.uiState.value.bypassMode)
        assertTrue(writes.isEmpty())

        release.complete(Unit)
        assertEquals(BaseEvent.Finish(BaseResult.Changed(restartService = true, refreshList = false)), vm.events.first())
        assertEquals(initial.copy(selected = setOf("com.example.app"), perAppProxyEnabled = true), writes.last())
    }

    @Test
    fun failedSwitchWriteKeepsPreviousValueAndCanBeRetried() = runTest(dispatcher) {
        var fail = true
        val vm = viewModel { if (fail) error("could not save") }

        vm.onAction(PerAppProxyAction.PerAppProxyChanged(true))
        mockStatic(Log::class.java).use { runCurrent() }

        assertTrue(vm.events.first() is BaseEvent.Message)
        assertFalse(vm.uiState.value.isClosing)
        assertFalse(vm.uiState.value.perAppProxyEnabled)

        fail = false
        vm.onAction(PerAppProxyAction.PerAppProxyChanged(true))
        vm.onAction(PerAppProxyAction.Back)
        assertEquals(BaseEvent.Finish(BaseResult.Changed(restartService = true, refreshList = false)), vm.events.first())
    }

    private fun viewModel(save: suspend (PerAppProxyPreferences) -> Unit): PerAppProxyViewModel {
        val repo = object : PerAppProxyRepository(mock(), mock(), mock(), dispatcher) {
            override fun loadPreferences() = initial

            override suspend fun loadApps(selectedSnapshot: Set<String>): List<AppInfo> {
                return emptyList()
            }

            override fun filter(apps: List<AppInfo>, query: String): List<AppInfo> = apps

            override suspend fun savePreferences(preferences: PerAppProxyPreferences) = save(preferences)
        }
        return PerAppProxyViewModel(repo).also { store.put("per-app-proxy", it) }
    }
}
