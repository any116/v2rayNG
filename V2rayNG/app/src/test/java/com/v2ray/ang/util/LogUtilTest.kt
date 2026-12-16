package com.v2ray.ang.util

import android.util.Log
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.AppDatabase
import com.v2ray.ang.data.dao.SettingsDao
import com.v2ray.ang.data.entities.SettingsEntry
import com.v2ray.ang.data.settings.SettingsStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class LogUtilTest {

    @AfterEach
    fun resetLogLevel() {
        LogUtil.setLogLevel(null)
    }

    @Test
    fun settingsRefreshUpdatesTheLogLevelWithoutRestartingTheProcess() = runTest {
        mockStatic(Log::class.java).use { logs ->
            val dao = mock<SettingsDao>()
            val store = SettingsStore(dao, mock<AppDatabase>(), UnconfinedTestDispatcher(testScheduler))
            whenever(dao.all()).thenReturn(listOf(level("off")), listOf(level("debug")))

            store.refresh()
            LogUtil.e(AppConfig.TAG, "suppressed")
            logs.verify({ Log.println(Log.ERROR, AppConfig.TAG, "suppressed") }, never())

            store.refresh()
            LogUtil.d(AppConfig.TAG, "refreshed")
            logs.verify { Log.println(Log.DEBUG, AppConfig.TAG, "refreshed") }
        }
    }

    @Test
    fun committedLogLevelWritesAndDeletionTakeEffectImmediately() = runTest {
        mockStatic(Log::class.java).use { logs ->
            val dao = mock<SettingsDao>()
            val store = SettingsStore(dao, mock<AppDatabase>(), UnconfinedTestDispatcher(testScheduler))
            whenever(dao.all()).thenReturn(emptyList())
            store.refresh()

            store.putString(AppConfig.PREF_LOGLEVEL, "debug")
            LogUtil.d(AppConfig.TAG, "committed")
            logs.verify { Log.println(Log.DEBUG, AppConfig.TAG, "committed") }

            store.putString(AppConfig.PREF_LOGLEVEL, null)
            LogUtil.d(AppConfig.TAG, "default-suppressed")
            logs.verify({ Log.println(Log.DEBUG, AppConfig.TAG, "default-suppressed") }, never())
            LogUtil.w(AppConfig.TAG, "default-warning")
            logs.verify { Log.println(Log.WARN, AppConfig.TAG, "default-warning") }
        }
    }

    private fun level(value: String) = SettingsEntry(AppConfig.PREF_LOGLEVEL, value, SettingsStore.KIND_STRING)
}
