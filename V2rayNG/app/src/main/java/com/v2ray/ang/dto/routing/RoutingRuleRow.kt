package com.v2ray.ang.dto.routing

import androidx.compose.runtime.Immutable

@Immutable
data class RoutingRuleRow(
    val id: String,
    val remarks: String,
    val detail: String,
    val outboundTag: String,
    val locked: Boolean,
    val enabled: Boolean
)
