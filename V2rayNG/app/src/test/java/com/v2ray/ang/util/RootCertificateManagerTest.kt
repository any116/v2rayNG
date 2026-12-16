package com.v2ray.ang.util

import android.net.Uri
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class RootCertificateManagerTest {

    @Test
    fun customDnsPreservesPlainAddressesInBothServerForms() {
        val addresses = listOf("1.1.1.1", "localhost", "fakedns", "2001:db8::1", "tcp://dns.example:53")
        mockStatic(Uri::class.java).use { uris ->
            for (address in addresses) {
                val uri = mock<Uri>()
                whenever(uri.scheme).thenReturn(if (address.startsWith("tcp:")) "tcp" else null)
                uris.`when`<Uri> { Uri.parse(address) }.thenReturn(uri)
            }
            val dns = JsonParser.parseString(
                """{"servers":["1.1.1.1","localhost","fakedns","2001:db8::1",{"address":"tcp://dns.example:53","port":53}]}"""
            ).asJsonObject
            val original = dns.deepCopy()

            applyCustomDns(dns, "/private/root.pem")

            assertEquals(original, dns)
        }
    }

    @Test
    fun customDnsStillAppliesRootsToTlsServerAddresses() {
        mockStatic(Uri::class.java).use { uris ->
            val address = "tls+local://dns.example:853"
            val transformed = "$address?xrayRootCertFile=%2Fprivate%2Froot.pem"
            val uri = mock<Uri>()
            val builder = mock<Uri.Builder>()
            val result = mock<Uri>()
            whenever(uri.scheme).thenReturn("tls+local")
            whenever(uri.buildUpon()).thenReturn(builder)
            whenever(builder.appendQueryParameter("xrayRootCertFile", "/private/root.pem")).thenReturn(builder)
            whenever(builder.build()).thenReturn(result)
            whenever(result.toString()).thenReturn(transformed)
            uris.`when`<Uri> { Uri.parse(address) }.thenReturn(uri)
            val dns = JsonParser.parseString("""{"servers":["$address",{"address":"$address","port":853}]}""")
                .asJsonObject

            applyCustomDns(dns, "/private/root.pem")

            val servers = dns.getAsJsonArray("servers")
            assertEquals(transformed, servers[0].asString)
            assertEquals(transformed, servers[1].asJsonObject["address"].asString)
            assertEquals(853, servers[1].asJsonObject["port"].asInt)
        }
    }

    private fun applyCustomDns(dns: JsonObject, rootFile: String) {
        val method = RootCertificateManager::class.java.getDeclaredMethod(
            "applyCustomDnsSettings", JsonObject::class.java, String::class.java
        )
        method.isAccessible = true
        method.invoke(RootCertificateManager, dns, rootFile)
    }
}
