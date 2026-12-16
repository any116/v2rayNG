package com.v2ray.ang.util

import android.content.ContentResolver
import android.content.Context
import android.provider.Settings
import android.util.Base64
import android.util.Log
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class UtilsPlatformTest {

    @Test
    fun xudpBaseKeyUsesTheActualAndroidId() {
        val resolver = mock<ContentResolver>()
        val context = mock<Context>()
        whenever(context.contentResolver).thenReturn(resolver)
        Mockito.mockStatic(Settings.Secure::class.java).use { secure ->
            Mockito.mockStatic(Base64::class.java).use { base64 ->
                secure.`when`<String?> { Settings.Secure.getString(resolver, Settings.Secure.ANDROID_ID) }
                    .thenReturn("first-device-id", "second-device-id", null)
                base64.`when`<String> {
                    Base64.encodeToString(Mockito.any(ByteArray::class.java), Mockito.anyInt())
                }.thenAnswer { invocation ->
                    val bytes = invocation.getArgument<ByteArray>(0)
                    assertEquals(Base64.NO_PADDING or Base64.URL_SAFE or Base64.NO_WRAP, invocation.getArgument<Int>(1))
                    java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
                }

                for (id in listOf("first-device-id", "second-device-id")) {
                    val expected = java.util.Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(id.toByteArray(Charsets.UTF_8).copyOf(32))
                    assertEquals(expected, Utils.getDeviceIdForXUDPBaseKey(context))
                }
                assertEquals("", Utils.getDeviceIdForXUDPBaseKey(context))
                assertEquals("", Utils.getDeviceIdForXUDPBaseKey(null))
            }
        }
    }

    @Test
    fun clipboardWrapperPreservesPlatformWriteFailures() {
        Mockito.mockStatic(Log::class.java).use {
            val context = mock<Context>()
            whenever(context.getSystemService(Context.CLIPBOARD_SERVICE)).thenThrow(SecurityException("denied"))

            assertFalse(Utils.setClipboard(context, "content"))
        }
    }
}
