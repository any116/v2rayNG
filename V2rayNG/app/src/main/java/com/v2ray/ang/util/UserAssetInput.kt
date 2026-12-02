package com.v2ray.ang.util

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object UserAssetInput {
    fun url(value: String?): HttpUrl? = value?.trim()?.toHttpUrlOrNull()

    fun isFileName(name: String): Boolean = name.isNotBlank() && name != "." && name != ".." &&
        name.none { it == '/' || it == '\\' || it.isISOControl() } && name.toByteArray().size <= 255

    fun suggestedFileName(value: String): String = url(value)?.pathSegments?.lastOrNull()?.takeIf(::isFileName).orEmpty()
}
