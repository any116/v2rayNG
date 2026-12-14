package com.v2ray.ang.enums.core

enum class BrowserDialerMode(val value: String) {
    OKHTTP("OkHttp"),
    WEBVIEW("WebView");

    companion object {
        fun from(value: String?): BrowserDialerMode? = entries.firstOrNull { it.value == value }
    }
}
