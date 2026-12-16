package com.v2ray.ang.util

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import com.v2ray.ang.AppConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PackageUidResolverTest {

    @Test
    fun eachResolutionReadsTheCurrentUid() {
        mockStatic(Log::class.java).use {
            val manager = mock<PackageManager>()
            val context = mock<Context>()
            whenever(context.packageManager).thenReturn(manager)
            whenever(manager.getPackageUid("example.app", 0)).thenReturn(10001, 10002)

            assertEquals(listOf("10001"), PackageUidResolver.packageNamesToUids(context, listOf("example.app")))
            assertEquals(listOf("10002"), PackageUidResolver.packageNamesToUids(context, listOf("example.app")))
        }
    }

    @Test
    fun removedPackagesDoNotReuseTheirPreviousUid() {
        mockStatic(Log::class.java).use {
            val manager = mock<PackageManager>()
            val context = mock<Context>()
            whenever(context.packageManager).thenReturn(manager)
            whenever(manager.getPackageUid("example.app", 0))
                .thenReturn(10001)
                .thenThrow(PackageManager.NameNotFoundException("example.app"))
                .thenReturn(10003)

            assertEquals(listOf("10001"), PackageUidResolver.packageNamesToUids(context, listOf("example.app")))
            assertEquals(emptyList<String>(), PackageUidResolver.packageNamesToUids(context, listOf("example.app")))
            assertEquals(listOf("10003"), PackageUidResolver.packageNamesToUids(context, listOf("example.app")))
        }
    }

    @Test
    fun unidentifiedPackageKeepsItsSentinelWithoutQueryingAndroid() {
        mockStatic(Log::class.java).use {
            val manager = mock<PackageManager>()
            val context = mock<Context>()
            whenever(context.packageManager).thenReturn(manager)

            assertEquals(
                listOf("-1"),
                PackageUidResolver.packageNamesToUids(context, listOf(AppConfig.UNIDENTIFIED_PACKAGE))
            )
            verify(manager, never()).getPackageUid(AppConfig.UNIDENTIFIED_PACKAGE, 0)
        }
    }
}
