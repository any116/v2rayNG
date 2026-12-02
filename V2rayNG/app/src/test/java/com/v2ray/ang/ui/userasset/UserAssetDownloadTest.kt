package com.v2ray.ang.ui.userasset

import androidx.lifecycle.ViewModelStore
import com.v2ray.ang.data.repository.UserAssetRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class UserAssetDownloadTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val repo = mock<UserAssetRepository> {
        on { geoSource() } doReturn "old"
        on { geoSources() } doReturn listOf("old", "new")
        on { observeAssets() } doReturn flowOf(emptyList())
    }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun immediateDownloadUsesSelectedSourceAndIgnoresRepeatedClicks() = runTest(dispatcher) {
        val saved = CompletableDeferred<Unit>()
        val downloaded = CompletableDeferred<Int>()
        whenever(repo.setGeoSource("new")).doSuspendableAnswer { saved.await() }
        whenever(repo.downloadAll(any(), any())).doSuspendableAnswer { downloaded.await() }
        val vm = UserAssetViewModel(repo).also { store.put("assets", it) }

        vm.onAction(UserAssetAction.GeoSourceSelected("new"))
        repeat(2) { vm.onAction(UserAssetAction.DownloadClicked) }
        runCurrent()
        verify(repo).downloadAll(eq("new"), any())
        assertNotNull(vm.downloadProgress.value)

        downloaded.complete(1)
        saved.complete(Unit)
        runCurrent()
        assertNull(vm.downloadProgress.value)
    }
}
