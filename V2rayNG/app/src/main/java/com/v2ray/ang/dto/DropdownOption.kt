package com.v2ray.ang.dto

import androidx.compose.runtime.Immutable

@Immutable
data class DropdownOption(val value: String, val source: Source) {
    enum class Source { BUILTIN, PROFILE }
    val key: String get() = "${source.name}:$value"
}
