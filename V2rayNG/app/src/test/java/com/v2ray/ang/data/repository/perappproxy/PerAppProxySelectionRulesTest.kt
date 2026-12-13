package com.v2ray.ang.data.repository.perappproxy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PerAppProxySelectionRulesTest {

    private val installed = setOf("com.example.app", "com.example.app.beta", "android")

    @Test
    fun exportedBypassSelectionRestoresTheRecordedModeAndPackages() {
        val selection = PerAppProxySelection(setOf("com.example.app.beta", "com.example.absent"), bypassMode = true)

        assertEquals(selection, decodeClipboardSelection(encodeClipboardSelection(selection), installed, false))
        assertEquals(selection, decodeClipboardSelection(encodeClipboardSelection(selection), installed, true))
        assertEquals(selection, decodeClipboardSelection(encodeClipboardSelection(selection), emptySet(), false))
    }

    @Test
    fun plainPackageListMatchesWholeNamesAndUsesTheCurrentMode() {
        val content = "com.example.app.beta\r\n"

        assertEquals(
            PerAppProxySelection(setOf("com.example.app.beta"), bypassMode = false),
            decodeClipboardSelection(content, installed, false)
        )
        assertEquals(
            PerAppProxySelection(setOf("com.example.app", "android"), bypassMode = true),
            decodeClipboardSelection(content, installed, true)
        )
    }

    @Test
    fun invalidOrUnmatchedClipboardContentsDoNotProduceASelection() {
        for (content in listOf("", "null", "plain text", "true", "false\nnot a package", "com.example.absent")) {
            assertNull(decodeClipboardSelection(content, installed, true))
        }
    }

    @Test
    fun recommendedListMatchesWholeNamesAndKeepsTheGoogleExceptions() {
        val apps = installed + setOf("com.google.android.maps", "com.google.android.webview", "com.googlefake.app")
        val recommendations = setOf("com.example.app.beta", "com.google.android.webview")

        assertEquals(
            setOf("com.example.app.beta", "com.google.android.maps"),
            resolveRecommendedSelection(apps, recommendations, bypassMode = false)
        )
        assertEquals(
            setOf("com.example.app", "android", "com.google.android.webview", "com.googlefake.app"),
            resolveRecommendedSelection(apps, recommendations, bypassMode = true)
        )
    }
}
