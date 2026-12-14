package com.v2ray.ang.fmt

import com.v2ray.ang.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.net.URI
import java.util.Base64

class ShareFormatTest {
    @Test
    fun customOutboundPreservesUnmodeledFields() {
        val (profile, raw) = CustomOutboundFmt.parse(
            """{"tag":"name","protocol":"custom","extra":true,"settings":{"extension":[123]}}"""
        )
        val json = checkNotNull(JsonUtil.parseString(raw))
        assertEquals("name", profile.remarks)
        assertEquals("proxy", json["tag"].asString)
        assertEquals(true, json["extra"].asBoolean)
        assertEquals(123, json.getAsJsonObject("settings").getAsJsonArray("extension")[0].asInt)
    }

    @Test
    fun endpointAndFragmentHandling() {
        assertNull(VlessFmt.parse("vless://id@example.com?type=tcp"))
        assertNull(SocksFmt.parse("socks://example.org:65536"))
        assertNull(MasqueFmt.parse("masque://:443"))
        assertEquals(emptyMap<String, String>(), FmtBase().getQueryParam(URI("https://example.org")))
        val profile = checkNotNull(VmessFmt.parse("vmess://id@example.com:443?type=ws#HK%252F01"))
        assertEquals("HK%2F01", profile.remarks)
        assertEquals("ws", profile.network)
    }

    @Test
    fun transportFieldsSurviveSharing() {
        val tcp = checkNotNull(VlessFmt.parse("vless://id@host:443?type=tcp&headerType=http&path=/x"))
        assertEquals("/x", VlessFmt.parse("vless://" + VlessFmt.toUri(tcp))?.path)
        val kcp = checkNotNull(VlessFmt.parse("vless://id@host:443?type=kcp&headerType=dns&host=test"))
        assertEquals("test", VlessFmt.parse("vless://" + VlessFmt.toUri(kcp))?.host)
    }

    @Test
    fun vmessExportsEditedTransportFields() {
        val profile = checkNotNull(VmessFmt.parse("vmess://id@example.com:443?type=grpc")).apply {
            path = "stale"
            host = "stale"
            serviceName = "service"
            authority = "authority"
        }
        fun export() = checkNotNull(JsonUtil.parseString(String(Base64.getDecoder().decode(VmessFmt.toUri(profile)))))
        assertEquals("service", export()["path"].asString)
        assertEquals("authority", export()["host"].asString)
        profile.network = "kcp"
        profile.seed = "seed"
        assertEquals("seed", export()["path"].asString)
    }
}
