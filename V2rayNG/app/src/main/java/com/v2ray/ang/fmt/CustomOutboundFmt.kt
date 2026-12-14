package com.v2ray.ang.fmt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.dto.core.V2rayConfig
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.util.JsonUtil

object CustomOutboundFmt : FmtBase() {
    fun parse(str: String): Pair<ProfileItem, String> {
        val json = requireNotNull(JsonUtil.parseString(str))
        val outbound = requireNotNull(JsonUtil.fromJson(str, V2rayConfig.OutboundBean::class.java))
        val config = ProfileItem.create(EConfigType.CUSTOM_OUTBOUND)

        config.remarks = outbound.tag.orEmpty().ifEmpty { System.currentTimeMillis().toString() }
        config.server = outbound.getServerAddress()
        config.serverPort = outbound.getServerPort()?.toString()

        json.addProperty("tag", AppConfig.TAG_PROXY)
        return config to json.toString()
    }
}
