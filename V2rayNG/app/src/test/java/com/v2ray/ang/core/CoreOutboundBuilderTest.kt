package com.v2ray.ang.core

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.dto.core.V2rayConfig.OutboundBean
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.MultiplexPolicy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CoreOutboundBuilderTest {

    @Test
    fun nativeMultiplexMissingPoolFieldsStayOmitted() {
        val outbound = checkNotNull(JsonUtil.fromJson(
            """{"protocol":"vless","settings":{"multiplex":{"maxInnerConns":16}}}""",
            OutboundBean::class.java
        ))
        assertEquals(16, outbound.settings?.multiplex?.maxInnerConns)
        assertNull(outbound.settings?.multiplex?.xudpMaxInnerConns)
        assertNull(outbound.settings?.multiplex?.maxReuseTimes)
    }

    @Test
    fun nativeMultiplexIsSerializedOnlyInsideProtocolSettings() {
        listOf(EConfigType.VLESS, EConfigType.VMESS).forEach { type ->
            val profile = ProfileItem.create(type).apply {
                server = "example.com"
                serverPort = "443"
                password = "e805ae7a-fb61-4de6-a150-3157221b4dd2"
                multiplex = ProfileMultiplex(16, 0, "allow")
            }
            val outbound = checkNotNull(CoreOutboundBuilder.createInitOutbound(type))
            outbound.settings?.multiplex = MultiplexPolicy.resolve(profile, false, ProfileMultiplex())
            val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(outbound)))
            assertTrue(!json.has("mux"))
            val multiplex = json.getAsJsonObject("settings").getAsJsonObject("multiplex")
            assertEquals(16, multiplex.get("maxInnerConns").asInt)
            assertEquals(0, multiplex.get("xudpMaxInnerConns").asInt)
            assertEquals("allow", multiplex.get("xudpProxyUDP443").asString)
            assertTrue(!multiplex.has("enabled"))
            // Renamed or dropped keys are ignored by Xray, so a stale name must never be emitted.
            assertTrue(!multiplex.has("concurrency"))
            assertTrue(!multiplex.has("xudpConcurrency"))
            assertTrue(!multiplex.has("maxReuseTimes"))
            profile.multiplex = ProfileMultiplex(0, 0)
            outbound.settings?.multiplex = MultiplexPolicy.resolve(profile, true, ProfileMultiplex(8, 8))
            assertNull(outbound.settings?.multiplex)
        }
    }

    @Test
    fun templateTransportKeepsFolderSecretsAndObject() {
        val template = """
            {"put":{"url":"https://storage.example/put/{name}"},
             "get":{"url":"https://storage.example/get/{name}"},
             "delete":{"url":"https://storage.example/delete/{name}"},
             "list":{"url":"https://storage.example/list/{prefix}","namesRegex":"([^<]+)"}}
        """.trimIndent()
        val profile = xdriveProfile().apply {
            service = AppConfig.XDRIVE_SERVICE_TEMPLATE
            endpoint = "folder"
            secrets = "user, pass"
            this.template = template
        }
        val stream = OutboundBean.StreamSettingsBean()

        CoreOutboundBuilder.populateTransportSettings(stream, profile)

        val settings = checkNotNull(stream.xdriveSettings)
        assertEquals("folder", settings.endpoint)
        assertEquals(AppConfig.XDRIVE_SERVICE_TEMPLATE, settings.service)
        assertEquals(listOf("user", "pass"), settings.secrets)
        assertEquals(JsonUtil.parseString(template).toString(), settings.template.toString())
    }

    @Test
    fun s3TransportKeepsSettingsAsAnObjectAndCredentialOrder() {
        val profile = s3Profile()
        val outbound = checkNotNull(CoreOutboundBuilder.convert(profile))
        val stream = checkNotNull(outbound.streamSettings)
        val settings = checkNotNull(stream.xdriveSettings)
        val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(settings)))

        assertEquals(AppConfig.XDRIVE_SERVICE_S3, settings.service)
        assertEquals("https://s3.example.com/bucket", settings.endpoint)
        assertEquals(listOf("access", "secret", "token"), settings.secrets)
        assertEquals(JsonUtil.parseString(profile.s3), json.getAsJsonObject("s3"))
        assertNull(settings.template)
        assertEquals(128, outbound.settings?.multiplex?.maxInnerConns)
    }

    @Test
    fun xdriveExtraIsMergedWithoutReplacingBackendSettings() {
        val profile = s3Profile().apply {
            xdriveExtra = """{"segmentBytes":65536,"sessionTtlSeconds":60,"xmux":{"maxConnections":"1-2"}}"""
        }
        val outbound = checkNotNull(CoreOutboundBuilder.convert(profile))
        val settings = checkNotNull(outbound.streamSettings?.xdriveSettings)
        val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(settings)))

        assertEquals(65536, json.get("segmentBytes").asInt)
        assertEquals(60, json.get("sessionTtlSeconds").asInt)
        assertEquals("1-2", json.getAsJsonObject("xmux").get("maxConnections").asString)
        assertEquals(JsonUtil.parseString(profile.s3), json.getAsJsonObject("s3"))
        assertEquals(listOf("access", "secret", "token"), settings.secrets)
        assertEquals(128, outbound.settings?.multiplex?.maxInnerConns)
        assertTrue(!json.has("extra"))
    }

    @Test
    fun invalidXdriveExtraDoesNotGenerateAnOutbound() {
        listOf("[]", """{"service":"local"}""", """{"segmentBytes":-1}""").forEach { extra ->
            assertNull(CoreOutboundBuilder.convert(s3Profile().apply { xdriveExtra = extra }))
        }
    }

    @Test
    fun dbTransportKeepsEndpointOptionsAndCredentials() {
        val profile = xdriveProfile().apply {
            service = AppConfig.XDRIVE_SERVICE_DB
            endpoint = "mysql://db.example.org/mydb/objects"
            secrets = "user, password"
            db = """{"maxOpenConns":8,"maxIdleConns":4}"""
        }
        val outbound = checkNotNull(CoreOutboundBuilder.convert(profile))
        val settings = checkNotNull(outbound.streamSettings?.xdriveSettings)
        val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(settings)))
        assertEquals(AppConfig.XDRIVE_SERVICE_DB, settings.service)
        assertEquals(profile.endpoint, settings.endpoint)
        assertTrue(!json.has("remoteFolder"))
        assertNull(settings.template)
        assertNull(settings.s3)
        assertEquals(listOf("user", "password"), settings.secrets)
        assertEquals(JsonUtil.parseString(profile.db), json.getAsJsonObject("db"))
    }

    @Test
    fun s3SettingsAreNotEmittedForOtherServices() {
        val profile = s3Profile().apply { service = AppConfig.XDRIVE_SERVICE_LOCAL }
        val stream = OutboundBean.StreamSettingsBean()

        CoreOutboundBuilder.populateTransportSettings(stream, profile)

        assertNull(stream.xdriveSettings?.s3)
        assertNull(stream.xdriveSettings?.secrets)
    }

    @Test
    fun invalidS3ProfilesAreNotConvertedIntoCoreOutbounds() {
        assertNotNull(CoreOutboundBuilder.convert(s3Profile().apply { secrets = "access, secret" }))
        val defaults = checkNotNull(CoreOutboundBuilder.convert(s3Profile().copy(s3 = null)))
        assertNull(checkNotNull(defaults.streamSettings?.xdriveSettings).s3)
        assertNotNull(CoreOutboundBuilder.convert(s3Profile().copy(s3 = "{}")))
        assertNull(CoreOutboundBuilder.convert(s3Profile().apply { s3 = "{\"bucket\":\"bucket\"}" }))
        assertNull(CoreOutboundBuilder.convert(s3Profile().apply { secrets = "access, , token" }))
        assertNull(CoreOutboundBuilder.convert(s3Profile().apply { endpoint = "/streams" }))
    }

    private fun s3Profile() = xdriveProfile().apply {
        service = AppConfig.XDRIVE_SERVICE_S3
        endpoint = "https://s3.example.com/bucket"
        secrets = "access, secret, token"
        s3 = """{"region":"us-east-1","prefix":"streams/client/"}"""
    }

    @Test
    fun invalidXdriveProfilesAreNotConvertedIntoCoreOutbounds() {
        assertNull(CoreOutboundBuilder.convert(xdriveProfile()))
        assertNull(CoreOutboundBuilder.convert(xdriveProfile().apply { flow = "xtls-rprx-vision" }))
        assertNull(CoreOutboundBuilder.convert(xdriveProfile().apply { method = "none" }))
        assertNull(CoreOutboundBuilder.convert(xdriveProfile().copy(configType = EConfigType.VMESS)))
    }

    @Test
    fun tlsOutboundDefaultsToSystemCertificateRoots() {
        val profile = ProfileItem.create(EConfigType.VMESS).apply {
            server = "example.com"
            serverPort = "443"
            security = AppConfig.TLS
            finalMask = "{}"
        }
        val stream = OutboundBean.StreamSettingsBean()

        CoreOutboundBuilder.populateTlsSettings(stream, profile, "example.com")

        assertEquals(true, stream.tlsSettings?.useSystemCA)
        assertEquals(false, stream.tlsSettings?.disableSystemRoot)
    }

    @Test
    fun masqueWarpOutboundUsesWarpSettingsAndSkipsBasicAuthentication() {
        val profile = ProfileItem.create(EConfigType.MASQUE).apply {
            server = "162.159.198.2"
            serverPort = "443"
            network = NetworkType.MASQUE.type
            security = AppConfig.TLS
            masqueWarp = true
            masqueWarpPrivateKey = "private-key"
            masqueWarpPublicKey = "public-key"
            masqueWarpAddress = "172.16.0.2/32,2606:4700:110:8a36::2/128"
            username = "ignored-user"
            password = "ignored-password"
        }

        val outbound = checkNotNull(CoreOutboundBuilder.convert(profile))
        val stream = checkNotNull(outbound.streamSettings)
        val masque = checkNotNull(stream.masqueSettings)
        val warp = checkNotNull(masque.warp)

        assertEquals("private-key", warp.privateKey)
        assertEquals("public-key", warp.publicKey)
        assertEquals(
            listOf("172.16.0.2/32", "2606:4700:110:8a36::2/128"),
            warp.address
        )
        assertNull(masque.headers)
        assertNull(masque.path)
        assertEquals(AppConfig.MASQUE_WARP_SNI, stream.tlsSettings?.serverName)
        assertEquals(false, stream.tlsSettings?.allowInsecure)
        assertNotNull(stream.tlsSettings)
        assertTrue(JsonUtil.toJson(outbound).contains("\"warp\""))
    }

    @Test
    fun hysteriaPortHoppingUsesUdpMaskInsteadOfQuicParams() {
        val profile = hysteriaProfile().apply {
            portHopping = "443,5000-6000"
            portHoppingInterval = "10-20"
            bandwidthUp = "10 mbps"
            bandwidthDown = "20 mbps"
        }
        val stream = OutboundBean.StreamSettingsBean()

        CoreOutboundBuilder.populateTransportSettings(stream, profile)

        val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(stream)))
        val finalmask = json.getAsJsonObject("finalmask")
        val masks = finalmask.getAsJsonArray("udp")
        assertEquals(1, masks.size())
        assertEquals(
            JsonUtil.parseString(
                """
                    {"type":"udphop","settings":{"mode":"intervalLocal,intervalRemote",
                     "remotePorts":"443,5000-6000","interval":"10-20"}}
                """.trimIndent()
            ),
            masks[0]
        )
        val quicParams = finalmask.getAsJsonObject("quicParams")
        assertEquals("brutal", quicParams.get("congestion").asString)
        assertEquals("10 mbps", quicParams.get("brutalUp").asString)
        assertEquals("20 mbps", quicParams.get("brutalDown").asString)
        assertNull(quicParams.get("udpHop"))
        assertEquals(2, stream.hysteriaSettings?.version)
        assertEquals("auth", stream.hysteriaSettings?.auth)
    }

    @Test
    fun hysteriaPortHoppingPrecedesSalamanderMask() {
        val profile = hysteriaProfile().apply {
            portHopping = "5000-6000"
            obfs = "salamander"
            obfsPassword = "obfs-password"
        }
        val stream = OutboundBean.StreamSettingsBean()

        CoreOutboundBuilder.populateTransportSettings(stream, profile)

        val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(stream)))
        val masks = json.getAsJsonObject("finalmask").getAsJsonArray("udp")
        assertEquals(listOf("udphop", "salamander"), masks.map { it.asJsonObject.get("type").asString })
        assertEquals("30", masks[0].asJsonObject.getAsJsonObject("settings").get("interval").asString)
        assertEquals("obfs-password", masks[1].asJsonObject.getAsJsonObject("settings").get("password").asString)
    }

    @Test
    fun hysteriaPortHoppingKeepsIntervalNormalization() {
        val intervals = listOf(
            null to "30",
            "" to "30",
            "  " to "30",
            "4" to "30",
            "5" to "5",
            " 10 " to "10",
            "invalid" to "30",
            "1-3" to "5-5",
            "20-10" to "20-20",
            "10 - 20" to "10-20",
            "x-20" to "30",
            "1-2-3" to "30"
        )
        intervals.forEach { (input, expected) ->
            val profile = hysteriaProfile().apply {
                portHopping = "5000-6000"
                portHoppingInterval = input
            }
            val stream = OutboundBean.StreamSettingsBean()

            CoreOutboundBuilder.populateTransportSettings(stream, profile)

            val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(stream)))
            val hop = json.getAsJsonObject("finalmask").getAsJsonArray("udp")[0].asJsonObject
            assertEquals(expected, hop.getAsJsonObject("settings").get("interval").asString, "interval=$input")
        }
    }

    @Test
    fun hysteriaWithoutPortHoppingKeepsOptionalSalamanderMask() {
        listOf(null, "").forEach { ports ->
            listOf(null, "obfs-password").forEach { password ->
                val profile = hysteriaProfile().apply {
                    portHopping = ports
                    portHoppingInterval = "10"
                    obfs = if (password == null) null else "salamander"
                    obfsPassword = password
                }
                val stream = OutboundBean.StreamSettingsBean()

                CoreOutboundBuilder.populateTransportSettings(stream, profile)

                val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(stream)))
                val finalmask = json.getAsJsonObject("finalmask")
                assertNull(finalmask.getAsJsonObject("quicParams").get("udpHop"))
                if (password == null) {
                    assertNull(finalmask.get("udp"))
                } else {
                    val masks = finalmask.getAsJsonArray("udp")
                    assertEquals(1, masks.size())
                    assertEquals("salamander", masks[0].asJsonObject.get("type").asString)
                }
            }
        }
    }

    @Test
    fun customFinalMaskStillOverridesGeneratedHysteriaMasks() {
        val custom = """
            {"udp":[{"type":"udphop","settings":{"mode":"intervalRemote",
             "remotePorts":"8443","interval":"60"}}]}
        """.trimIndent()
        val profile = hysteriaProfile().apply {
            portHopping = "5000-6000"
            obfs = "salamander"
            obfsPassword = "obfs-password"
            finalMask = custom
        }
        val stream = OutboundBean.StreamSettingsBean()

        CoreOutboundBuilder.populateTransportSettings(stream, profile)

        val json = checkNotNull(JsonUtil.parseString(JsonUtil.toJson(stream)))
        assertEquals(JsonUtil.parseString(custom), json.getAsJsonObject("finalmask"))
    }

    private fun hysteriaProfile() = ProfileItem(configType = EConfigType.HYSTERIA2).apply {
        network = NetworkType.HYSTERIA.type
        password = "auth"
    }

    private fun xdriveProfile() = ProfileItem.create(EConfigType.VLESS).apply {
        remarks = "XDRIVE"
        server = "xdrive.example.com"
        serverPort = "443"
        password = "uuid"
        method = "native-encryption"
        network = NetworkType.XDRIVE.type
        service = AppConfig.XDRIVE_SERVICE_TEMPLATE
        template = "{}"
    }
}
