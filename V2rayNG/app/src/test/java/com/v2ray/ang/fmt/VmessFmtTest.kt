package com.v2ray.ang.fmt

import com.v2ray.ang.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.Base64

class VmessFmtTest {
    @Test
    fun singleQueryAndEditedTransportFields() {
        val node = checkNotNull(VmessFmt.parse("vmess://id@example.com:443?type=grpc"))
        node.host = "old-host"
        node.path = "old-path"
        node.authority = "new-host"
        node.serviceName = "new-path"
        val json = String(Base64.getDecoder().decode(VmessFmt.toUri(node)), Charsets.UTF_8)
        val qr = checkNotNull(JsonUtil.parseString(json))
        assertEquals("new-host", qr["host"].asString)
        assertEquals("new-path", qr["path"].asString)
    }
}
