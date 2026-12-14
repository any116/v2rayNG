package com.v2ray.ang.fmt

import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.dto.core.V2rayConfig
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.util.JsonUtil

object CustomFmt : FmtBase() {
    /**
     * Parses a JSON string into a ProfileItem object.
     *
     * @param str the JSON string to parse
     * @return the parsed ProfileItem object
     */
    fun parse(str: String): ProfileItem {
        val fullConfig = requireNotNull(JsonUtil.fromJson(str, V2rayConfig::class.java))
        val outbound = fullConfig.getProxyOutbound()
        val config = ProfileItem.create(EConfigType.CUSTOM)

        config.remarks = fullConfig.remarks ?: System.currentTimeMillis().toString()
        config.server = outbound?.getServerAddress()
        config.serverPort = outbound?.getServerPort()?.toString()

        return config
    }
}