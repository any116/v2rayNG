package com.v2ray.ang.core

import android.content.Context
import com.v2ray.ang.data.inMemoryDatabase
import com.v2ray.ang.data.profile
import com.v2ray.ang.data.subscription
import com.v2ray.ang.data.entities.RulesetItem
import com.v2ray.ang.enums.profile.EConfigType
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

internal class CoreConfigSnapshotTest {
    @Test
    fun runningPlanSurvivesSelectionReplacementAndDeletedProfiles() = runTest {
        val db = inMemoryDatabase()
        try {
            val profiles = db.profileDao()
            db.subscriptionDao().upsert(subscription("group").copy(nextProfile = "exit"))
            profiles.upsertAll(listOf(
                profile("a", subscriptionId = "group"),
                profile("exit", subscriptionId = "group"),
                profile("route", subscriptionId = "group"),
                profile("b", subscriptionId = "group")
            ))
            db.routingDao().upsert(RulesetItem(id = "rule", domain = listOf("example.test"), outboundTag = "route"))
            profiles.writeSelectedGuid("a")
            val snapshot = CoreConfigContextBuilder.build(
                mock<Context>(), "a", profiles, db.subscriptionDao(), db.routingDao()
            )!!

            profiles.writeSelectedGuid("b")
            profiles.deleteProfiles(listOf("a", "exit", "route"))

            assertEquals("b", profiles.selectedGuid())
            assertNull(profiles.findByGuid("a"))
            assertEquals("a", snapshot.selectedProfile.guid)
            assertEquals(listOf("exit", "a"), snapshot.resolvedOutbounds.first().resolvedProfiles.map { it.guid })
            assertEquals("route", snapshot.resolvedOutbounds.last().profile.guid)
            assertEquals("route", snapshot.routingRulesets.single().outboundTag)
        } finally {
            db.close()
        }
    }

    @Test
    fun customRawSurvivesDeletionForNetworkReload() = runTest {
        val db = inMemoryDatabase()
        try {
            val profiles = db.profileDao()
            db.subscriptionDao().upsert(subscription("group"))
            for (type in listOf(EConfigType.CUSTOM, EConfigType.CUSTOM_OUTBOUND)) {
                val p = profile(type.name, type = type, subscriptionId = "group")
                val raw = """{"protocol":"vless","settings":{"id":"session-credential"}}"""
                profiles.upsertWithRaw(p, raw)
                val snapshot = CoreConfigContextBuilder.build(
                    mock<Context>(), p.guid, profiles, db.subscriptionDao(), db.routingDao()
                )!!
                profiles.deleteProfiles(listOf(p.guid))

                assertNull(profiles.raw(p.guid))
                assertEquals(p.guid, snapshot.selectedProfile.guid)
                if (type == EConfigType.CUSTOM) {
                    assertEquals(raw, snapshot.rawConfig)
                } else {
                    assertEquals(raw, snapshot.resolvedOutbounds.single().rawConfig)
                }
            }
        } finally {
            db.close()
        }
    }
}
