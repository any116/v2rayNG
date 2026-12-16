package com.v2ray.ang.data.repository

import android.app.Application
import android.content.Context
import android.util.Log
import com.v2ray.ang.data.entities.RulesetItem
import com.v2ray.ang.data.dao.ProfileDao
import com.v2ray.ang.data.dao.RoutingDao
import com.v2ray.ang.data.settings.SettingsStore
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class RoutingClipboardTest {

    @Test
    fun failedClipboardWriteDoesNotReportSuccessfulExport() = runTest {
        mockStatic(Log::class.java).use {
            val app = mock<Application>()
            val routingDao = mock<RoutingDao>()
            whenever(routingDao.all()).thenReturn(listOf(RulesetItem(id = "rule", outboundTag = "proxy")))
            whenever(app.getSystemService(Context.CLIPBOARD_SERVICE)).thenThrow(SecurityException("denied"))
            val repo = RoutingRepository(
                app,
                mock<ProfileDao>(),
                routingDao,
                mock<SettingsStore>(),
                StandardTestDispatcher(testScheduler)
            )

            assertFalse(repo.exportToClipboard())
        }
    }
}
