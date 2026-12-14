package com.v2ray.ang.data

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.RulesetItem
import com.v2ray.ang.data.entities.SubscriptionItem
import com.v2ray.ang.data.profile.toPayloadItem
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.dto.profile.ProfileImportRecord
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

internal class DataConsistencyTest {
    @Test
    fun staleResponsesCannotReplaceProfilesOrAdvanceTheTimestamp() = runTest {
        val db = inMemoryDatabase()
        try {
            val subs = db.subscriptionDao()
            val profiles = db.profileDao()
            val old = subscription("s")
            val current = old.copy(url = "https://example.test/new")
            subs.upsert(current)
            profiles.upsert(profile("original", subscriptionId = "s"))
            suspend fun replace(expected: SubscriptionItem): Int {
                val batches = Channel<List<ProfileImportRecord>>(1)
                batches.send(listOf(ProfileImportRecord(profile("replacement"))))
                batches.close()
                return profiles.importGroupBatchesPrefetched("s", batches, false, 1, expected)
            }
            assertEquals(0, replace(old))
            assertEquals(listOf("original"), profiles.guidsInGroup("s"))
            assertEquals(current, subs.find("s"))
            assertEquals(1, replace(current))
            val committed = subs.find("s")!!
            val ids = profiles.guidsInGroup("s")
            assertEquals(0, replace(current))
            assertEquals(ids, profiles.guidsInGroup("s"))
            subs.updateEditable(current.copy(remarks = "changed"))
            subs.setEnabled("s", false)
            assertEquals(committed.copy(remarks = "changed", enabled = false), subs.find("s"))
        } finally {
            db.close()
        }
    }

    @Test
    fun unreadableRowsDoNotStopBackfillOrBecomeFallbacks() = runTest {
        val db = inMemoryDatabase()
        try {
            val profiles = db.profileDao()
            val subs = db.subscriptionDao()
            subs.upsert(subscription("s"))
            val broken = profile("a", subscriptionId = "s")
            profiles.upsertAll(listOf(broken, profile("b", subscriptionId = "s"), profile("c", subscriptionId = "s")))
            profiles.upsertPayload(broken.toPayloadItem().copy(content = "{}"))
            assertEquals(2, profiles.backfillDedupeKeys("s", batch = 1))
            profiles.putSelectedGuid("b")
            assertFalse(profiles.selectProfile("a"))
            profiles.deleteProfiles(listOf("b"))
            assertEquals("c", profiles.selectedGuid())
            profiles.saveManualProfile(profile("d"), null, subs, false)
            assertNotNull(subs.find(AppConfig.DEFAULT_SUBSCRIPTION_ID))
            profiles.putSelectedGuid("d")
            subs.removeWithDefault(AppConfig.DEFAULT_SUBSCRIPTION_ID, "Default", profiles)
            assertEquals("c", profiles.selectedGuid())
            profiles.deleteProfiles(listOf("c"))
            assertNull(profiles.selectedGuid())
        } finally {
            db.close()
        }
    }

    @Test
    fun refreshPreservesQueuedValuesAndDeletes() = runTest {
        val db = inMemoryDatabase()
        try {
            val store = SettingsStore(db.settingsDao(), db, StandardTestDispatcher(testScheduler))
            store.refresh()
            store.putString("key", "old")
            store.setStringAsync("key", "one")
            store.setStringAsync("key", "two")
            assertEquals("two", store.string("key"))
            val last = store.setStringAsync("key", null)
            store.refresh()
            assertNull(store.string("key"))
            last.join()
            assertNull(db.settingsDao().value("key"))
        } finally {
            db.close()
        }
    }

    @Test
    fun readingRulesRepairsTheEmptyKeyOnlyOnce() = runTest {
        val db = inMemoryDatabase()
        try {
            val rules = db.routingDao()
            rules.upsert(RulesetItem(remarks = "retained"))
            val repaired = rules.repairedRules().single()
            assertFalse(repaired.id.isEmpty())
            assertEquals(listOf(repaired), rules.repairedRules())
            assertNull(rules.find(""))
        } finally {
            db.close()
        }
    }
}
