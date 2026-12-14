package com.v2ray.ang.fmt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.CoreOutboundBuilder
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.dto.core.V2rayConfig.OutboundBean
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.net.URI

class Hysteria2FmtTest {

    @Test
    fun geckoDefaultsTo512Through1200ForBothUriSchemes() {
        listOf(AppConfig.HYSTERIA2, AppConfig.HY2).forEach { scheme ->
            val profile = Hysteria2Fmt.parse("${scheme}auth@example.com:443?obfs=gecko&obfs-password=secret")

            assertEquals(EConfigType.HYSTERIA2, profile.configType)
            assertEquals(NetworkType.HYSTERIA.type, profile.network)
            assertEquals("gecko", profile.obfs)
            assertEquals("secret", profile.obfsPassword)
            assertEquals(512, profile.minPacketSize)
            assertEquals(1200, profile.maxPacketSize)
            assertEquals("512-1200", obfsMask(profile)?.settings?.packetSize)
        }
    }

    @Test
    fun geckoCustomPacketSizesReachTheSerializedSalamanderMask() {
        val profile = parse("obfs=gecko&obfs-password=secret&minPacketSize=600&maxPacketSize=1100")
        val mask = checkNotNull(obfsMask(profile))
        val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(mask)))

        assertEquals(600, profile.minPacketSize)
        assertEquals(1100, profile.maxPacketSize)
        assertEquals("salamander", json.get("type").asString)
        assertEquals("secret", json.getAsJsonObject("settings").get("password").asString)
        assertEquals("600-1100", json.getAsJsonObject("settings").get("packetSize").asString)
    }

    @Test
    fun missingGeckoRangeEndpointsDefaultIndependently() {
        val minOnly = parse("obfs=gecko&obfs-password=secret&minPacketSize=700")
        val maxOnly = parse("obfs=gecko&obfs-password=secret&maxPacketSize=1000")

        assertEquals(700, minOnly.minPacketSize)
        assertEquals(1200, minOnly.maxPacketSize)
        assertEquals("700-1200", obfsMask(minOnly)?.settings?.packetSize)
        assertEquals(512, maxOnly.minPacketSize)
        assertEquals(1000, maxOnly.maxPacketSize)
        assertEquals("512-1000", obfsMask(maxOnly)?.settings?.packetSize)
    }

    @Test
    fun geckoUriRoundTripPreservesDefaultAndCustomRanges() {
        listOf("", "&minPacketSize=600&maxPacketSize=1100").forEach { sizes ->
            val original = Hysteria2Fmt.parse(
                "${AppConfig.HYSTERIA2}auth%3Apass@example.com:443" +
                    "?obfs=gecko&obfs-password=secret%26%2B%3D%20value" +
                    "$sizes&sni=tls.example.com&mport=5000-6000&pinSHA256=pin#Gecko%20node"
            )
            val exported = shareUri(original)
            val query = Hysteria2Fmt.getQueryParam(queryUri(exported))
            val restored = Hysteria2Fmt.parse(exported)

            assertEquals("gecko", query["obfs"])
            assertFalse(query.containsKey("minPacketSize"))
            assertFalse(query.containsKey("maxPacketSize"))
            assertEquals(original.obfs, restored.obfs)
            assertEquals(original.obfsPassword, restored.obfsPassword)
            assertEquals(512, restored.minPacketSize)
            assertEquals(1200, restored.maxPacketSize)
            assertEquals(original.password, restored.password)
            assertEquals(original.server, restored.server)
            assertEquals(original.portHopping?.substringBefore(',')?.substringBefore('-') ?: original.serverPort, restored.serverPort)
            assertEquals(original.remarks, restored.remarks)
            assertEquals(original.sni, restored.sni)
            assertEquals(original.portHopping, restored.portHopping)
            assertEquals(original.portHopping, restored.serverPort)
            assertEquals(original.pinnedCA256, restored.pinnedCA256)
            assertEquals(NetworkType.HYSTERIA.type, restored.network)
            assertEquals(obfsMask(original)?.settings?.password, obfsMask(restored)?.settings?.password)
        }
    }

    @Test
    fun noneAndMissingObfsDoNotEnableObfuscationFromAPassword() {
        listOf("", "&obfs=", "&obfs=none", "&obfs=NONE").forEach { obfs ->
            val profile = parse("obfs-password=secret$obfs&minPacketSize=600&maxPacketSize=1100")
            val query = Hysteria2Fmt.getQueryParam(queryUri(shareUri(profile)))

            assertNull(profile.obfs)
            assertNull(obfsMask(profile))
            assertFalse(query.containsKey("obfs"))
            assertFalse(query.containsKey("obfs-password"))
            assertFalse(query.containsKey("minPacketSize"))
            assertFalse(query.containsKey("maxPacketSize"))
        }
    }

    @Test
    fun disabledProfileObfsIsNeitherExportedNorEmittedAsAMask() {
        listOf(null, "", "none", "NONE").forEach { obfs ->
            val profile = parse("obfs=gecko&obfs-password=secret").copy(obfs = obfs)
            val query = Hysteria2Fmt.getQueryParam(queryUri(shareUri(profile)))

            assertNull(obfsMask(profile))
            assertFalse(query.containsKey("obfs"))
            assertFalse(query.containsKey("obfs-password"))
            assertFalse(query.containsKey("minPacketSize"))
            assertFalse(query.containsKey("maxPacketSize"))
        }
    }

    @Test
    fun salamanderNeverSetsPacketSizeEvenWithStoredGeckoSizes() {
        listOf("", "&minPacketSize=600&maxPacketSize=1100").forEach { sizes ->
            val profile = parse("obfs=salamander&obfs-password=secret$sizes")
            val mask = checkNotNull(obfsMask(profile))
            val query = Hysteria2Fmt.getQueryParam(queryUri(shareUri(profile)))
            val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(mask)))

            assertEquals("salamander", profile.obfs)
            assertEquals("salamander", mask.type)
            assertEquals("secret", mask.settings?.password)
            assertNull(mask.settings?.packetSize)
            assertFalse(json.getAsJsonObject("settings").has("packetSize"))
            assertEquals("salamander", query["obfs"])
            assertEquals("secret", query["obfs-password"])
            assertFalse(query.containsKey("minPacketSize"))
            assertFalse(query.containsKey("maxPacketSize"))
        }
        val profile = parse("obfs=salamander&obfs-password=secret")
        assertNull(profile.minPacketSize)
        assertNull(profile.maxPacketSize)
    }

    @Test
    fun geckoProfileWithoutExplicitSizesStillGeneratesPadding() {
        val profile = parse("obfs=gecko&obfs-password=secret").copy(
            minPacketSize = null,
            maxPacketSize = null
        )
        val query = Hysteria2Fmt.getQueryParam(queryUri(shareUri(profile)))

        assertEquals("gecko", query["obfs"])
        assertFalse(query.containsKey("minPacketSize"))
        assertFalse(query.containsKey("maxPacketSize"))
        assertEquals("512-1200", obfsMask(profile)?.settings?.packetSize)
    }

    @Test
    fun officialShareOmitsClientSpecificTransportAndBandwidthSettings() {
        val profile = parse("obfs=gecko&obfs-password=secret&mport=5000-6000&hop-interval=15").apply {
            bandwidthUp = "2Mbps"
            bandwidthDown = "10Mbps"
        }
        val uri = shareUri(profile)
        val query = Hysteria2Fmt.getQueryParam(URI(uri))
        assertEquals("5000-6000", profile.portHopping)
        assertEquals("hysteria2://auth@example.com:5000-6000/", uri.substringBefore('?'))
        assertFalse(query.containsKey("mport"))
        assertFalse(query.containsKey("upMbps"))
        assertFalse(query.containsKey("upmbps"))
        assertFalse(query.containsKey("downmbps"))
        assertFalse(query.containsKey("minPacketSize"))
        assertFalse(query.containsKey("maxPacketSize"))
    }

    @Test
    fun genericTransportQueryCannotReplaceHysteriaTransport() {
        val profile = parse("obfs=gecko&obfs-password=secret&type=tcp")

        assertEquals(NetworkType.HYSTERIA.type, profile.network)
        assertEquals("512-1200", obfsMask(profile)?.settings?.packetSize)
    }

    private fun queryUri(link: String): URI {
        val query = link.substringAfter('?', "").substringBefore('#')
        return URI("https://example.com/?$query")
    }

    private fun parse(query: String): ProfileItem =
        Hysteria2Fmt.parse("${AppConfig.HYSTERIA2}auth@example.com:443?$query")

    private fun shareUri(profile: ProfileItem): String = AppConfig.HYSTERIA2 + Hysteria2Fmt.toUri(profile)

    private fun obfsMask(profile: ProfileItem): OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean? {
        val stream = OutboundBean.StreamSettingsBean()
        CoreOutboundBuilder.populateTransportSettings(stream, profile)
        val finalMask = stream.finalmask as OutboundBean.StreamSettingsBean.FinalMaskBean
        return finalMask.udp?.singleOrNull { it.type == "salamander" }
    }

    @Test
    fun officialAuthorityAndEchSurviveSharingWithoutLocalBandwidth() {
        val original = Hysteria2Fmt.parse(
            "hy2://user:pa%40ss@[2001:db8::1]:123,5000-6000/?ech=A%2BB%2F%3D#A%2520B"
        )
        val uri = shareUri(original.copy(bandwidthUp = "5Mbps", bandwidthDown = "6Mbps"))
        assertEquals("user:pa%40ss@[2001:db8::1]:123,5000-6000/", uri.substringAfter("://").substringBefore('?'))
        assertFalse(uri.contains("Mbps"))
        assertFalse(uri.contains("mport="))
        val restored = Hysteria2Fmt.parse(uri)
        assertEquals("123", restored.serverPort)
        assertEquals("123,5000-6000", restored.portHopping)
        assertEquals("user:pa@ss", restored.password)
        assertEquals("A+B/=", restored.echConfigList)
        assertEquals("A%20B", restored.remarks)
        assertEquals("443", Hysteria2Fmt.parse("hy2://example.com/").serverPort)
    }

    @Test
    fun optionalAuthDefaultPortAndEncodedRemarks() {
        val profile = Hysteria2Fmt.parse("hy2://example.org/?ech=QUJD%2B%2F%3D&security=none#HK%252F01")
        assertEquals("443", profile.serverPort)
        assertEquals("HK%2F01", profile.remarks)
        assertEquals(AppConfig.TLS, profile.security)
        val link = shareUri(profile)
        assertFalse(link.contains('@'))
        assertEquals("QUJD+/=", Hysteria2Fmt.parse(link).echConfigList)
    }

    @Test
    fun multiPortAuthorityAndXrayExtensionsRoundTripWithoutClientTuning() {
        val profile = Hysteria2Fmt.parse(
            "hy2://name:p%40ss@[2001:db8::1]:123,5000-6000/?hop-interval=15&fp=chrome&vcn=test&pcs=a,b#multi"
        ).apply {
            bandwidthUp = "2Mbps"
            bandwidthDown = "10Mbps"
        }
        assertEquals("2001:db8::1", profile.server)
        assertEquals("123", profile.serverPort)
        assertEquals("123,5000-6000", profile.portHopping)
        val link = shareUri(profile)
        assertEquals("hysteria2://name:p%40ss@[2001:db8::1]:123,5000-6000/", link.substringBefore('?'))
        assertFalse(link.contains("Mbps"))
        val restored = Hysteria2Fmt.parse(link)
        assertNull(restored.portHoppingInterval)
        assertEquals("a,b", restored.pinnedCA256)
        assertEquals("test", restored.verifyPeerCertByName)
        assertEquals("chrome", restored.fingerPrint)
    }

    @Test
    fun legacyPortQueriesAreExportedInAuthority() {
        for (key in listOf("ports", "mport")) {
            val link = shareUri(parse("$key=5000-6000&hop-interval=5"))
            assertEquals("hysteria2://auth@example.com:5000-6000/", link.substringBefore('?'))
            assertFalse(link.contains("$key="))
            assertEquals("5000", Hysteria2Fmt.parse(link).serverPort)
        }
    }
}
