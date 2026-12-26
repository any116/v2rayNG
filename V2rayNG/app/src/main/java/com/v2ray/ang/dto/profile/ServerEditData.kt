package com.v2ray.ang.dto.profile

import com.v2ray.ang.AppConfig
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.dto.subscription.SubscriptionOption

data class ServerEditData(
    val profile: ServerFormData?,
    val configType: EConfigType = EConfigType.VMESS,
    val isSelected: Boolean = false,
    val rawContent: String = "",
    val subscriptions: List<SubscriptionOption> = emptyList(),
    val multiplexDefaultEnabled: Boolean = false,
    val multiplexDefaults: ProfileMultiplexData = ProfileMultiplexData(
        AppConfig.MUX_MAX_INNER_CONNS_DEFAULT,
        AppConfig.MUX_MAX_INNER_CONNS_DEFAULT
    )
)
