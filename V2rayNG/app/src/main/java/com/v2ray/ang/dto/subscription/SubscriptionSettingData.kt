package com.v2ray.ang.dto.subscription

/** Minimal list projection for the subscription settings screen. */
data class SubscriptionSettingData(
    val guid: String,
    val remarks: String,
    val url: String,
    val lastUpdated: Long,
    val enabled: Boolean
)
