package com.v2ray.ang.ui.main

import android.net.Uri
import androidx.lifecycle.ViewModelStore
import com.v2ray.ang.data.repository.CheckUpdateRepository
import com.v2ray.ang.data.repository.MainRepository
import com.v2ray.ang.data.repository.MainServiceEvent
import com.v2ray.ang.data.repository.SubRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class MainRequestViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val checkUpdateRepo = mock<CheckUpdateRepository>()
    private val repo = mock<MainRepository> {
        on { serviceEvents } doReturn MutableSharedFlow<MainServiceEvent>()
        on { serviceState } doReturn MutableStateFlow<Boolean?>(null)
    }
    private val subRepo = mock<SubRepository> {
        on { groupRemoved } doReturn MutableSharedFlow<String>()
    }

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
    fun cancellingDuringTargetLookupPreventsBatchStart() = runTest(dispatcher) {
        val lookup = CompletableDeferred<List<String>>()
        whenever(repo.guidsInScope("", "")).doSuspendableAnswer { lookup.await() }
        val vm = viewModel()

        vm.onAction(MainAction.TestAllServers)
        runCurrent()
        vm.onAction(MainAction.CancelTesting)
        lookup.complete(listOf("guid"))
        runCurrent()

        assertFalse(vm.uiState.value.isTesting)
        verify(repo, never()).clearTestResults(any())
        verify(repo, never()).startBatchTest(any(), any(), any(), any())
    }

    @Test
    fun cancellationWaitsForAnInFlightStartBeforeStoppingTheService() = runTest(dispatcher) {
        val start = CompletableDeferred<Unit>()
        whenever(repo.guidsInScope("", "")).thenReturn(listOf("guid"))
        whenever(repo.startBatchTest(any(), any(), any(), any())).doSuspendableAnswer {
            withContext(NonCancellable) { start.await() }
        }
        val vm = viewModel()

        vm.onAction(MainAction.TestAllServers)
        runCurrent()
        vm.onAction(MainAction.CancelTesting)
        runCurrent()
        verify(repo, never()).cancelBatchTest(any())

        start.complete(Unit)
        runCurrent()
        verify(repo).cancelBatchTest(any())
    }

    @Test
    fun clearingSearchDuringPreparationDoesNotExpandBatchTargets() = runTest(dispatcher) {
        val targets = listOf("matching-guid")
        val clear = CompletableDeferred<Unit>()
        whenever(repo.guidsInScope("", "match")).thenReturn(targets)
        whenever(repo.clearTestResults(targets)).doSuspendableAnswer { clear.await() }
        val vm = viewModel()

        vm.onAction(MainAction.Search("match"))
        vm.onAction(MainAction.TestRealAllServers)
        runCurrent()
        vm.onAction(MainAction.Search(""))
        clear.complete(Unit)
        runCurrent()

        verify(repo).startBatchTest(any(), eq(""), eq(targets), eq(false))
    }

    @Test
    fun fileImportUsesThePickerGroupBeforeTheSelectedGroupIsRestored() = runTest(dispatcher) {
        val uri = mock<Uri>()
        whenever(repo.importConfigFromUri(uri, "group")).thenReturn(1 to 0)
        val vm = viewModel()

        vm.onAction(MainAction.ConfigFileSelected(uri, "group"))
        runCurrent()

        verify(repo).importConfigFromUri(uri, "group")
    }

    private fun viewModel(): MainViewModel = MainViewModel(repo, subRepo, checkUpdateRepo).also { store.put("main", it) }
}
