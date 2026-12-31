package com.v2ray.ang.fmt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

class VlessFmtTest {

    @Test
    fun s3FieldsRoundTripThroughVlessUri() {
        val profile = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = "S3"
            server = "xdrive.example.com"
            serverPort = "443"
            password = "uuid"
            method = "native-encryption"
            network = NetworkType.XDRIVE.type
            endpoint = "https://s3.example.com/bucket"
            service = AppConfig.XDRIVE_SERVICE_S3
            secrets = "access, secret+/=, token+/="
            s3 = """{"region":"us-east-1","prefix":"streams/client/"}"""
            xdriveExtra = """{"flushIntervalMs":10,"xmux":{"maxConnections":"1-2"}}"""
        }

        val parsed = checkNotNull(VlessFmt.parse(AppConfig.VLESS + VlessFmt.toUri(profile)))

        assertEquals(profile.network, parsed.network)
        assertEquals(profile.service, parsed.service)
        assertEquals(profile.endpoint, parsed.endpoint)
        assertEquals(profile.secrets, parsed.secrets)
        assertEquals(profile.s3, parsed.s3)
        assertEquals(profile.xdriveExtra, parsed.xdriveExtra)
        assertEquals(null, parsed.xhttpExtra)
    }

    @Test
    fun legacyXdriveLinksWithoutEndpointAreRejected() {
        val link = AppConfig.VLESS +
            "uuid@xdrive.example.com:443?type=xdrive&service=db&encryption=native-encryption&remoteFolder=redis%3A%2F%2Fdb.example.org%2F0"

        assertEquals(null, VlessFmt.parse(link))
    }

    @Test
    fun xdriveLinksCarryOnlyTheSelectedStorage() {
        val profile = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = "DB"
            server = "xdrive.example.com"
            serverPort = "443"
            password = "uuid"
            method = "native-encryption"
            network = NetworkType.XDRIVE.type
            endpoint = "redis://db.example.org/0"
            service = AppConfig.XDRIVE_SERVICE_DB
            secrets = "password"
            db = """{"prefix":"link-a"}"""
            s3 = "{}"
        }

        val link = AppConfig.VLESS + VlessFmt.toUri(profile)
        val restored = checkNotNull(VlessFmt.parse(link))

        assertEquals(false, link.contains("remoteFolder="))
        assertEquals(false, link.contains("s3="))
        assertEquals(profile.endpoint, restored.endpoint)
        assertEquals(profile.db, restored.db)
        assertEquals(null, restored.s3)
    }

    @Test
    fun xdriveFieldsRoundTripThroughVlessUri() {
        val profile = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = "XDRIVE"
            server = "xdrive.example.com"
            serverPort = "443"
            password = "uuid"
            method = "native-encryption"
            network = NetworkType.XDRIVE.type
            security = AppConfig.TLS
            endpoint = "folder"
            service = AppConfig.XDRIVE_SERVICE_TEMPLATE
            secrets = "user, pass"
            template = "{\"put\":{\"url\":\"https://storage.example/{name}\"}}"
        }

        val parsed = VlessFmt.parse(AppConfig.VLESS + VlessFmt.toUri(profile))

        assertNotNull(parsed)
        assertEquals(NetworkType.XDRIVE.type, parsed?.network)
        assertEquals("folder", parsed?.endpoint)
        assertEquals(AppConfig.XDRIVE_SERVICE_TEMPLATE, parsed?.service)
        assertEquals("user, pass", parsed?.secrets)
        assertEquals(profile.template, parsed?.template)
    }
}
