package com.v2ray.ang.dto.subscription

data class SubEditValues(
    val remarks: String = "",
    val url: String = "",
    val userAgent: String = "",
    val requestHeaders: String = "",
    val filter: String = "",
    val enabled: Boolean = true,
    val autoUpdate: Boolean = false,
    val updateInterval: Long = 1440,
    val allowInsecureUrl: Boolean = false,
    val prevProfile: String? = null,
    val nextProfile: String? = null,
)

data class SubEditData(
    val values: SubEditValues?,
    val confirmRemove: Boolean
)
