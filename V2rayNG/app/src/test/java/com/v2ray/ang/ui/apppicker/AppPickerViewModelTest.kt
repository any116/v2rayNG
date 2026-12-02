package com.v2ray.ang.ui.apppicker

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.repository.AppListRepository
import com.v2ray.ang.dto.AppInfo
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseEvent
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.components.closeSearchField
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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

@OptIn(ExperimentalCoroutinesApi::class)
class AppPickerViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val apps = listOf(
        AppInfo("", AppConfig.UNIDENTIFIED_PACKAGE, false),
        AppInfo("App A", "com.a", false),
        AppInfo("App B", "com.b", false)
    )

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun viewModel(
        selected: List<String> = emptyList(),
        load: suspend () -> List<AppInfo> = { apps }
    ): AppPickerViewModel {
        val repo = object : AppListRepository(mock(), dispatcher) {
            override suspend fun loadApps(selectedSnapshot: Set<String>, includeUnidentified: Boolean) = load()
        }
        // Navigation stores a List<String> argument as a String array in the handle.
        val handle = SavedStateHandle(
            mapOf(AppRoute.EXTRA_PICKER_SELECTED to selected.toTypedArray())
        )
        return AppPickerViewModel(repo, handle, dispatcher).also { store.put("picker", it) }
    }

    @Test
    fun intentArgumentsSeedTheSelection() {
        val viewModel = viewModel(listOf("com.a", "com.b"))

        assertEquals(setOf("com.a", "com.b"), viewModel.uiState.value.selected)
        assertEquals(AppPickerUiState.DEFAULT_TITLE_RES, viewModel.uiState.value.titleRes)
    }

    @Test
    fun togglingAppAddsThenRemovesIt() {
        val viewModel = viewModel()

        viewModel.onAction(AppPickerAction.ToggleApp("com.a"))
        assertEquals(setOf("com.a"), viewModel.uiState.value.selected)

        viewModel.onAction(AppPickerAction.ToggleApp("com.a"))
        assertEquals(emptySet<String>(), viewModel.uiState.value.selected)
    }

    @Test
    fun closingSearchClearsTheQuery() {
        val viewModel = viewModel()

        viewModel.onAction(AppPickerAction.SearchOpen)
        viewModel.onAction(AppPickerAction.QueryChanged(AppPickerFilter("v2ray", "Unknown app")))
        assertEquals("v2ray", viewModel.uiState.value.filter.query)

        val input = TextFieldState("v2ray")
        input.setTextAndPlaceCursorAtEnd("last unobserved keystroke")
        closeSearchField(input) { viewModel.onAction(AppPickerAction.SearchClose) }

        assertEquals("", input.text.toString())
        assertEquals(TextRange.Zero, input.selection)
        assertEquals(AppPickerFilter.Unfiltered, viewModel.uiState.value.filter)
        assertFalse(viewModel.uiState.value.searchActive)
    }

    @Test
    fun backClosesSearchBeforeClosingTheScreen() {
        val viewModel = viewModel()
        viewModel.onAction(AppPickerAction.SearchOpen)

        viewModel.onAction(AppPickerAction.Back)

        assertFalse(viewModel.uiState.value.searchActive)
    }

    @Test
    fun backWithoutChangesReportsCancelled() = runTest(dispatcher) {
        val viewModel = viewModel(listOf("com.a"))

        viewModel.onAction(AppPickerAction.Back)

        val event = viewModel.events.first()
        assertTrue(event is BaseEvent.Finish)
        assertEquals(BaseResult.Cancelled, (event as BaseEvent.Finish).result)
    }

    @Test
    fun backAfterChangesReportsSortedSelection() = runTest(dispatcher) {
        val viewModel = viewModel(listOf("com.b"))
        viewModel.onAction(AppPickerAction.ToggleApp("com.a"))

        viewModel.onAction(AppPickerAction.Back)

        val event = viewModel.events.first()
        assertEquals(
            BaseResult.Selected(listOf("com.a", "com.b")),
            (event as BaseEvent.Finish).result
        )
    }

    @Test
    fun bulkSelectionRequiresResultsForTheLiveInput() = runTest(dispatcher) {
        val viewModel = viewModel(listOf("com.b"))
        runCurrent()
        val filter = AppPickerFilter("com.a", "Unknown app")

        viewModel.onAction(AppPickerAction.SelectAll(filter))
        assertEquals(setOf("com.b"), viewModel.uiState.value.selected)

        viewModel.onAction(AppPickerAction.QueryChanged(filter))
        assertNull(viewModel.uiState.value.bulkSelectionFilter)
        viewModel.onAction(AppPickerAction.InvertSelection(filter))
        assertEquals(setOf("com.b"), viewModel.uiState.value.selected)

        advanceTimeBy(300)
        runCurrent()
        assertEquals(filter, viewModel.uiState.value.bulkSelectionFilter)
        viewModel.onAction(AppPickerAction.SelectAll(filter))
        assertEquals(setOf("com.a", "com.b"), viewModel.uiState.value.selected)
        viewModel.onAction(AppPickerAction.InvertSelection(filter))
        assertEquals(setOf("com.b"), viewModel.uiState.value.selected)
    }

    @Test
    fun loadingPublishesOnlyTheLatestQueryAndCloseDiscardsAPendingQuery() = runTest(dispatcher) {
        val loading = CompletableDeferred<List<AppInfo>>()
        val viewModel = viewModel { loading.await() }
        runCurrent()
        viewModel.onAction(AppPickerAction.QueryChanged(AppPickerFilter("com.a", "Unknown app")))
        advanceTimeBy(300)
        runCurrent()
        assertFalse(viewModel.uiState.value.isEmptyResult)

        val latest = AppPickerFilter("com.b", "Unknown app")
        viewModel.onAction(AppPickerAction.QueryChanged(latest))
        loading.complete(apps)
        runCurrent()
        assertEquals(latest, viewModel.uiState.value.appliedFilter)
        assertEquals(listOf("com.b"), viewModel.uiState.value.apps.map { it.packageName })

        viewModel.onAction(AppPickerAction.QueryChanged(AppPickerFilter("com.a", "Unknown app")))
        viewModel.onAction(AppPickerAction.SearchClose)
        runCurrent()
        advanceTimeBy(300)
        runCurrent()
        assertEquals(AppPickerFilter.Unfiltered, viewModel.uiState.value.appliedFilter)
        assertEquals(apps.map { it.packageName }, viewModel.uiState.value.apps.map { it.packageName })
    }

    @Test
    fun unknownAppMatchesTheCurrentLocalizedLabel() = runTest(dispatcher) {
        val viewModel = viewModel()
        runCurrent()
        val filter = AppPickerFilter("未知应用", "未知应用（无法识别 UID）")
        viewModel.onAction(AppPickerAction.QueryChanged(filter))
        advanceTimeBy(300)
        runCurrent()
        assertEquals(AppConfig.UNIDENTIFIED_PACKAGE, viewModel.uiState.value.apps.single().packageName)

        viewModel.onAction(AppPickerAction.QueryChanged(filter.copy(unidentifiedAppName = "Unknown app")))
        advanceTimeBy(300)
        runCurrent()
        assertTrue(viewModel.uiState.value.isEmptyResult)
    }
}
