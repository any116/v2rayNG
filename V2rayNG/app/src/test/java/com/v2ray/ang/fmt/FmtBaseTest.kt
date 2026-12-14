package com.v2ray.ang.fmt

import com.v2ray.ang.enums.profile.NetworkType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import java.net.URI

class FmtBaseTest {

    private val fmt = object : FmtBase() {}

    @Test
    fun queryValueKeepsUnencodedEqualsSigns() {
        val params = fmt.getQueryParam(
            URI("vless://id@example.com:443?type=ws&path=/ws?ed=2048&ech=AEX+/AEE==&security=tls")
        )

        assertEquals("/ws?ed=2048", params["path"])
        assertEquals("AEX+/AEE==", params["ech"])
        assertEquals("tls", params["security"])
    }

    @Test
    fun pairsWithoutValueAreSkipped() {
        val params = fmt.getQueryParam(URI("vless://id@example.com:443?security=tls&&flag&type=ws&"))

        assertEquals(mapOf("security" to "tls", "type" to "ws"), params)
        assertFalse(params.containsKey("flag"))
    }

    @Test
    fun bareKeysDoNotOverwriteEarlierValues() {
        val params = fmt.getQueryParam(URI("vless://id@example.com:443?type=ws&type&security=tls&security"))

        assertEquals(mapOf("type" to "ws", "security" to "tls"), params)
    }

    @Test
    fun explicitEmptyValuesAreKept() {
        val params = fmt.getQueryParam(URI("vless://id@example.com:443?path=/ws&path=&flag&security=tls"))

        assertEquals(mapOf("path" to "", "security" to "tls"), params)
    }

    @Test
    fun vlessLinkWithTrailingAmpersandIsParsed() {
        val profile = VlessFmt.parse("vless://id@example.com:443?security=tls&type=ws&path=%2Fws&#name")

        assertNotNull(profile)
        assertEquals("tls", profile!!.security)
        assertEquals(NetworkType.WS.type, profile.network)
        assertEquals("/ws", profile.path)
        assertEquals("name", profile.remarks)
    }

    @Test
    fun transportFieldsAndLiteralEscapesSurviveSharing() {
        for (query in listOf("type=tcp&headerType=http&path=%2Fa", "type=kcp&headerType=dns&host=example.org")) {
            val node = checkNotNull(VlessFmt.parse("vless://id@example.com:443?$query#HK%252F01"))
            val copy = checkNotNull(VlessFmt.parse("vless://" + VlessFmt.toUri(node)))
            assertEquals("HK%2F01", copy.remarks)
            assertEquals(node.path, copy.path)
            assertEquals(node.host, copy.host)
        }
    }

    @Test
    fun missingQueryAndInvalidEndpoints() {
        assertEquals(emptyMap<String, String>(), fmt.getQueryParam(URI("https://example.com")))
        assertEquals(null, VlessFmt.parse("vless://id@example.com?type=ws"))
        assertEquals(null, SocksFmt.parse("socks://example.com:65536"))
        assertEquals(null, MasqueFmt.parse("masque://example.com:0"))
    }
}
