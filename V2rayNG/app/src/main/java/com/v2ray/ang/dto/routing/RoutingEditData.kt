package com.v2ray.ang.dto.routing

import com.v2ray.ang.data.entities.RulesetItem

data class RoutingEditData(
    val ruleset: RulesetItem?,
    val canUseProcess: Boolean
)
