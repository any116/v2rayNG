package com.v2ray.ang.dto.core

data class ConfigResult(
    val status: Boolean,
    val guid: String? = null,
    val content: String = "",
    val errorMessage: String = ""
)
