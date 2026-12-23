package com.v2ray.ang.dto.routing

import com.v2ray.ang.data.entities.RulesetItem

data class RoutingRuleData(
    val id: String = "",
    val remarks: String = "",
    val locked: Boolean = false,
    val domain: List<String>? = null,
    val ip: List<String>? = null,
    val process: List<String>? = null,
    val protocol: List<String>? = null,
    val network: String? = null,
    val port: String? = null,
    val outboundTag: String = "",
)

data class RoutingEditData(
    val rule: RoutingRuleData?,
    val canUseProcess: Boolean
)

internal fun RulesetItem.toRoutingRuleData() = RoutingRuleData(
    id = id,
    remarks = remarks.orEmpty(),
    locked = locked == true,
    domain = domain,
    ip = ip,
    process = process,
    protocol = protocol,
    network = network,
    port = port,
    outboundTag = outboundTag,
)

internal fun RoutingRuleData.toRulesetItem() = RulesetItem(
    id = id,
    remarks = remarks,
    locked = locked,
    domain = domain,
    ip = ip,
    process = process,
    protocol = protocol,
    network = network,
    port = port,
    outboundTag = outboundTag,
)
