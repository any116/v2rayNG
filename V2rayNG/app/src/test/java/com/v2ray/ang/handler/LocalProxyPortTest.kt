package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.AppDatabase
import com.v2ray.ang.data.inMemoryDatabase
import com.v2ray.ang.data.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocalProxyPortTest {

    private val db: AppDatabase = inMemoryDatabase()

    @AfterEach
    fun closeDatabase() = db.close()

    @Test
    fun requestReadsTheCommittedPortEvenWhenItsSnapshotIsStale() = runBlocking {
        val daemon = SettingsStore(db.settingsDao(), db, Dispatchers.IO)
        val client = SettingsStore(db.settingsDao(), db, Dispatchers.IO)
        daemon.refresh()
        daemon.putBool(AppConfig.PREF_DYNAMIC_SOCKS_PORT, true)
        client.refresh()

        assertEquals(0, SettingsManager.getHttpPort(client, isXray = true))
        assertNull(db.settingsDao().value(AppConfig.CACHE_RUNTIME_SOCKS_PORT))

        val firstPort = SettingsManager.prepareSocksPort(daemon)
        assertTrue(firstPort in 10000..65534)
        assertEquals(firstPort, SettingsManager.getHttpPort(client, isXray = true))
        client.refresh()

        val nextPort = if (firstPort == 10000) 10001 else 10000
        daemon.putInt(AppConfig.CACHE_RUNTIME_SOCKS_PORT, nextPort)
        assertEquals(firstPort, client.int(AppConfig.CACHE_RUNTIME_SOCKS_PORT))
        assertEquals(nextPort, SettingsManager.getHttpPort(client, isXray = true))
        assertEquals(nextPort + 1, SettingsManager.getHttpPort(client, isXray = false))
    }

    @Test
    fun requestRejectsInvalidDynamicPortsWithoutOverwritingThem() = runBlocking {
        val settings = SettingsStore(db.settingsDao(), db, Dispatchers.IO)
        settings.refresh()
        settings.putBool(AppConfig.PREF_DYNAMIC_SOCKS_PORT, true)
        for (port in listOf(-1, 9999, 65536)) {
            settings.putInt(AppConfig.CACHE_RUNTIME_SOCKS_PORT, port)
            assertEquals(0, SettingsManager.getHttpPort(settings, isXray = true))
            assertEquals(port.toString(), db.settingsDao().value(AppConfig.CACHE_RUNTIME_SOCKS_PORT))
        }
        settings.putInt(AppConfig.CACHE_RUNTIME_SOCKS_PORT, 65535)
        assertEquals(65535, SettingsManager.getHttpPort(settings, isXray = true))
        assertEquals(0, SettingsManager.getHttpPort(settings, isXray = false))
    }

    @Test
    fun fixedModeUsesTheConfiguredPortAndDoesNotGenerateADynamicOne() = runBlocking {
        val settings = SettingsStore(db.settingsDao(), db, Dispatchers.IO)
        settings.refresh()
        settings.putString(AppConfig.PREF_SOCKS_PORT, "12345")
        settings.putInt(AppConfig.CACHE_RUNTIME_SOCKS_PORT, 54321)

        assertEquals(12345, SettingsManager.prepareSocksPort(settings))
        assertEquals(12345, SettingsManager.getHttpPort(settings, isXray = true))
        assertEquals(12346, SettingsManager.getHttpPort(settings, isXray = false))
        assertEquals("54321", db.settingsDao().value(AppConfig.CACHE_RUNTIME_SOCKS_PORT))
    }
}
