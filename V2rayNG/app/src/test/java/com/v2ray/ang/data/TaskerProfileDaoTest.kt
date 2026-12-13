package com.v2ray.ang.data

import com.v2ray.ang.data.profile.PROFILE_PAYLOAD_VERSION
import com.v2ray.ang.data.profile.toMetadataItem
import com.v2ray.ang.data.profile.toPayloadItem
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class TaskerProfileDaoTest {

    @Test
    fun taskerProfilesUseGlobalOrderAndExcludeMissingOrUnsupportedPayloads() = runTest {
        val db = inMemoryDatabase()
        try {
            val dao = db.profileDao()
            dao.upsertAll(listOf(profile("a", remarks = "First by GUID"), profile("b", remarks = "First by order")))
            dao.setSortOrder("b", -1L)
            dao.upsertMetadata(profile("missing").toMetadataItem())
            val unsupported = profile("unsupported")
            dao.upsertMetadata(unsupported.toMetadataItem())
            dao.upsertPayload(unsupported.toPayloadItem().copy(payloadVersion = PROFILE_PAYLOAD_VERSION + 1))

            val rows = dao.taskerProfiles(PROFILE_PAYLOAD_VERSION)
            assertEquals(listOf("b", "a"), rows.map { it.guid })
            assertEquals(listOf("First by order", "First by GUID"), rows.map { it.remarks })
        } finally {
            db.close()
        }
    }

    @Test
    fun invalidTaskerSelectionLeavesCurrentProfileIntact() = runTest {
        val db = inMemoryDatabase()
        try {
            val dao = db.profileDao()
            dao.upsertAll(listOf(profile("current"), profile("valid"), profile("corrupt")))
            dao.upsertPayload(profile("corrupt").toPayloadItem().copy(content = "{}"))
            dao.writeSelectedGuid("current")

            assertFalse(dao.selectTaskerProfile("deleted"))
            assertFalse(dao.selectTaskerProfile("corrupt"))
            assertEquals("current", dao.selectedGuid())
            assertTrue(dao.selectTaskerProfile("valid"))
            assertEquals("valid", dao.selectedGuid())
        } finally {
            db.close()
        }
    }
}
