package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UpdateCheckerManagerTest {
    @Test
    fun releaseVersionsSortAfterTheirPrereleasesAndIgnoreBuildMetadata() {
        assertTrue(UpdateCheckerManager.compareVersions("2.3.6", "2.3.6-rc.1") > 0)
        assertTrue(UpdateCheckerManager.compareVersions("2.3.6-beta.9", "2.3.6-beta.10") < 0)
        assertTrue(UpdateCheckerManager.compareVersions("2.3.6-alpha.1", "2.3.6-alpha.beta") < 0)
        assertEquals(0, UpdateCheckerManager.compareVersions("v2.3.6+build.1", "2.3.6+build.2"))
    }

    @Test
    fun numericPartsDoNotOverflowAndMissingCorePartsAreZero() {
        assertTrue(UpdateCheckerManager.compareVersions("99999999999999999999.0", "2.3.6") > 0)
        assertTrue(UpdateCheckerManager.compareVersions("2.3.6-rc.99999999999999999999", "2.3.6-rc.99") > 0)
        assertEquals(0, UpdateCheckerManager.compareVersions("2.3", "2.3.0"))
        assertEquals(0, UpdateCheckerManager.compareVersions("2.3.6-rc.01", "2.3.6-rc.1"))
    }
}
