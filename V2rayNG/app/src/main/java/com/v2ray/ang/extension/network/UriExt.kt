package com.v2ray.ang.extension.network

import java.net.URI

internal val URI.hostWithoutBrackets: String
    get() = host.orEmpty().removeSurrounding("[", "]")

internal fun String.concatUrl(vararg paths: String): String = buildString {
    append(this@concatUrl.trimEnd('/'))
    for (path in paths) {
        val segment = path.trim('/')
        if (segment.isNotEmpty()) append('/').append(segment)
    }
}
