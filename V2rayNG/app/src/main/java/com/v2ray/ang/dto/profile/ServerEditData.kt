package com.v2ray.ang.dto.profile

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.dto.subscription.SubscriptionOption

data class ServerEditData(
    val profile: ProfileItem?,
    val isSelected: Boolean = false,
    val rawContent: String = "",
    val subscriptions: List<SubscriptionOption> = emptyList(),
    val multiplexDefaultEnabled: Boolean = false,
    val multiplexDefaults: ProfileMultiplex = ProfileMultiplex(
        AppConfig.MUX_CONCURRENCY_DEFAULT, AppConfig.MUX_CONCURRENCY_DEFAULT
    )
)
