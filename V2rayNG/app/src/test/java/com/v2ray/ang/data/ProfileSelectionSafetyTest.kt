package com.v2ray.ang.data

import com.v2ray.ang.data.entities.ProfileRaw
import com.v2ray.ang.data.entities.ServerAffiliationInfo
import com.v2ray.ang.data.profile.ProfileReplacementIdentity
import com.v2ray.ang.dto.profile.ProfileImportRecord
import com.v2ray.ang.enums.profile.EConfigType
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class ProfileSelectionSafetyTest {
    @Test
    fun automaticCleanupKeepsSelectedFailureAndDeletesOtherFailures() = runTest {
        val db = inMemoryDatabase()
        try {
            val dao = db.profileDao()
            db.subscriptionDao().upsert(subscription("group"))
            dao.upsertAll(listOf("selected", "failed", "healthy").map {
                profile(it, subscriptionId = "group")
            })
            dao.writeSelectedGuid("selected")
            dao.upsertStats(listOf(
                ServerAffiliationInfo("selected", testDelayMillis = -1),
                ServerAffiliationInfo("failed", testDelayMillis = -1),
                ServerAffiliationInfo("healthy", testDelayMillis = 100)
            ))

            assertEquals(1, dao.deleteInvalidProfilesExceptSelected("group"))
            assertEquals("selected", dao.selectedGuid())
            assertNotNull(dao.findByGuid("selected"))
            assertNotNull(dao.findByGuid("healthy"))
            assertNull(dao.findByGuid("failed"))
            assertNull(dao.findPayloadByGuid("failed"))
            assertNull(dao.stats("failed"))
        } finally {
            db.close()
        }
    }

    @Test
    fun automaticCleanupUsesSelectionAtDeletionTime() = runTest {
        val db = inMemoryDatabase()
        try {
            val dao = db.profileDao()
            db.subscriptionDao().upsert(subscription("group"))
            dao.upsertAll(listOf("before", "now").map { profile(it, subscriptionId = "group") })
            dao.writeSelectedGuid("before")
            dao.upsertStats(listOf(
                ServerAffiliationInfo("before", testDelayMillis = -1),
                ServerAffiliationInfo("now", testDelayMillis = -1)
            ))
            dao.writeSelectedGuid("now")

            assertEquals(1, dao.deleteInvalidProfilesExceptSelected("group"))
            assertEquals("now", dao.selectedGuid())
            assertNotNull(dao.findByGuid("now"))
            assertNull(dao.findByGuid("before"))
        } finally {
            db.close()
        }
    }

    @Test
    fun customReplacementDistinguishesCredentialsButIgnoresJsonFormattingAndLabel() {
        for (type in listOf(EConfigType.CUSTOM, EConfigType.CUSTOM_OUTBOUND)) {
            val old = profile("old", type = type)
            val identity = ProfileReplacementIdentity(old, customRaw(type, "same", "old"))
            val renamed = old.copy(guid = "new", remarks = "renamed")
            assertTrue(identity.matches(renamed, customRaw(type, "same", "renamed", pretty = true)))
            assertFalse(identity.matches(renamed, customRaw(type, "different", "renamed")))
            assertFalse(identity.matches(renamed, null))
            assertFalse(ProfileReplacementIdentity(old, null).matches(renamed, null))
        }
    }

    @Test
    fun bothImportPathsSelectMatchingCustomRawRatherThanFirstMatchingAddress() = runTest {
        for (type in listOf(EConfigType.CUSTOM, EConfigType.CUSTOM_OUTBOUND)) {
            for (prefetched in listOf(false, true)) {
                val db = inMemoryDatabase()
                try {
                    val dao = db.profileDao()
                    db.subscriptionDao().upsert(subscription("group"))
                    val old = profile("old", type = type, subscriptionId = "group")
                    dao.upsertWithRaw(old, customRaw(type, "same", "old"))
                    dao.writeSelectedGuid("old")
                    val wrong = old.copy(guid = "wrong", remarks = "wrong")
                    val correct = old.copy(guid = "correct", remarks = "correct")
                    val wrongRaw = customRaw(type, "different", "wrong")
                    val correctRaw = customRaw(type, "same", "correct", pretty = true)
                    if (prefetched) {
                        val batches = Channel<List<ProfileImportRecord>>(2)
                        batches.send(listOf(ProfileImportRecord(wrong, wrongRaw)))
                        batches.send(listOf(ProfileImportRecord(correct, correctRaw)))
                        batches.close()
                        try {
                            dao.importGroupBatchesPrefetched("group", batches, append = false, profileCount = 2)
                        } finally {
                            batches.cancel()
                        }
                    } else {
                        dao.replaceGroup(
                            "group",
                            listOf(wrong, correct),
                            listOf(ProfileRaw(wrong.guid, wrongRaw), ProfileRaw(correct.guid, correctRaw)),
                            append = false
                        )
                    }
                    assertEquals("correct", dao.findByGuid(dao.selectedGuid()!!)!!.remarks)
                    assertEquals(correctRaw, dao.raw(dao.selectedGuid()!!))
                } finally {
                    db.close()
                }
            }
        }
    }

    private fun customRaw(type: EConfigType, credential: String, label: String, pretty: Boolean = false): String {
        val outbound = """{"protocol":"vless","settings":{"address":"1.2.3.4","port":443,"id":"$credential"}}"""
        return if (type == EConfigType.CUSTOM) {
            if (pretty) """{ "outbounds": [$outbound], "remarks": "$label", "inbounds": [], "routing": {} }"""
            else """{"remarks":"$label","inbounds":[],"routing":{},"outbounds":[$outbound]}"""
        } else {
            if (pretty) """{ "settings": {"id":"$credential", "port":443, "address":"1.2.3.4"}, "tag":"$label", "protocol":"vless" }"""
            else """{"tag":"$label","protocol":"vless","settings":{"address":"1.2.3.4","port":443,"id":"$credential"}}"""
        }
    }
}
