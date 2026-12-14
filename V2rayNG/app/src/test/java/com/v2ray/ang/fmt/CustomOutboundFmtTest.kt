package com.v2ray.ang.fmt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CustomOutboundFmtTest {
    @Test
    fun preservesUnmodeledSettingsWhenReplacingTag() {
        val raw = """{"protocol":"custom","tag":"name","settings":{"extra":[1,2]},"flag":true}"""
        val (node, saved) = CustomOutboundFmt.parse(raw)
        val expected = checkNotNull(JsonUtil.parseString(raw))
        expected.addProperty("tag", AppConfig.TAG_PROXY)
        assertEquals("name", node.remarks)
        assertEquals(expected, JsonUtil.parseString(saved))
    }
}
