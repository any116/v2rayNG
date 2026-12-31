package com.v2ray.ang.util

import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.XdriveConfigValidator.DbType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class XdriveConfigValidatorTest {

    @Test
    fun servicesIncludeDatabaseStorage() {
        assertTrue(AppConfig.XDRIVE_SERVICE_DB in XdriveConfigValidator.services)
        assertTrue(XdriveConfigValidator.usesSecrets(AppConfig.XDRIVE_SERVICE_DB))
        assertFalse(XdriveConfigValidator.usesSecrets(AppConfig.XDRIVE_SERVICE_LOCAL))
    }

    @Test
    fun s3UsesBucketEndpointAndOptionalRegionPrefixObject() {
        assertTrue(XdriveConfigValidator.isValidS3Endpoint("https://s3.example.com/bucket"))
        assertTrue(XdriveConfigValidator.isValidS3Endpoint("https://[::1]:9000/base/bucket"))
        assertFalse(XdriveConfigValidator.isValidS3Endpoint("https://user:pass@s3.example.com/bucket"))
        assertFalse(XdriveConfigValidator.isValidS3Endpoint("https://s3.example.com?token=secret"))
        assertTrue(XdriveConfigValidator.isValidS3("""{"region":"us-east-1","prefix":"streams/client/"}"""))
        assertTrue(XdriveConfigValidator.isValidS3(""))
        assertFalse(XdriveConfigValidator.isValidS3("""{"bucket":"bucket"}"""))
        assertFalse(XdriveConfigValidator.isValidS3("""{"prefix":"a/../b"}"""))
    }

    @Test
    fun databaseEndpointCredentialsAndOptionsFollowCoreDialects() {
        assertEquals(DbType.SQL, XdriveConfigValidator.dbType("mysql://db.example.org/mydb/objects"))
        assertEquals(DbType.SQL, XdriveConfigValidator.dbType("postgres://[::1]:5432/mydb/objects"))
        assertEquals(DbType.REDIS, XdriveConfigValidator.dbType("redis://db.example.org/0"))
        listOf(
            "redis://db/0/extra", "redis://db/-1", "redis://db/2147483648", "mysql://db/mydb/bad-name",
            "postgres://db/mydb", "mysql://user@db/a/t", "mysql://db/a%20b/t", "redis://db:0/0"
        ).forEach { assertEquals(null, XdriveConfigValidator.dbType(it), it) }
        assertTrue(XdriveConfigValidator.isValidDbSecrets(DbType.SQL, listOf("user", "password")))
        assertFalse(XdriveConfigValidator.isValidDbSecrets(DbType.SQL, listOf("password")))
        assertTrue(XdriveConfigValidator.isValidDbSecrets(DbType.REDIS, listOf("password")))
        assertFalse(XdriveConfigValidator.isValidDbSecrets(DbType.REDIS, listOf("", "password")))
        assertTrue(XdriveConfigValidator.isValidDb(DbType.REDIS, """{"prefix":"link-a"}"""))
        assertFalse(XdriveConfigValidator.isValidDb(DbType.REDIS, """{"maxOpenConns":8}"""))
        assertFalse(XdriveConfigValidator.isValidDb(DbType.REDIS, """{"autoCreateTable":false}"""))
        assertTrue(XdriveConfigValidator.isValidDb(DbType.SQL, """{"maxOpenConns":0,"maxIdleConns":8}"""))
        listOf(
            """{"prefix":"link-a"}""", """{"maxOpenConns":129}""", """{"maxIdleConns":9}""",
            """{"deleteBatchSize":65}""", """{"prefetchCount":33}""", """{"prefetchBytes":7}""",
            """{"prefetchBytes":8388609}""", """{"disablePrefetch":"true"}"""
        ).forEach { assertFalse(XdriveConfigValidator.isValidDb(DbType.SQL, it), it) }
    }

    @Test
    fun s3DefaultsAndInvalidPaths() {
        listOf(null, "{}", """{"region":"us-east-1"}""", """{"prefix":""}""").forEach {
            assertTrue(XdriveConfigValidator.isValidS3(it))
        }
        listOf("//a", "/a//", "/a/../b", "/a%2Fb", "/%2e", "/a%5Cb", "/a#").forEach {
            assertFalse(XdriveConfigValidator.isValidS3Endpoint("https://bucket.example.org$it"), it)
        }
        listOf("""{"region":1}""", """{"prefix":false}""", """{"region":"us/east"}""", """{"prefix":"/a"}""")
            .forEach { assertFalse(XdriveConfigValidator.isValidS3(it), it) }
    }

    @Test
    fun xmuxRejectsUnknownKeysAndConflictingLimits() {
        listOf(
            """{"xmux":{"maxConnections":"1-2","maxConcurrency":"3"}}""",
            """{"xmux":{"unknown":1}}""",
            """{"xmux":{"cMaxReuseTimes":"5-3"}}""",
            """{"xmux":{"hMaxReusableSecs":"-1"}}""",
            """{"xmux":{"hKeepAlivePeriod":"soon"}}"""
        ).forEach { assertTrue(XdriveConfigValidator.parseExtra(it) == null, it) }
        val valid = """{"xmux":{"maxConnections":"1-2","cMaxReuseTimes":"3","hKeepAlivePeriod":15}}"""
        assertTrue(XdriveConfigValidator.parseExtra(valid) != null)
    }

    @Test
    fun h3RequiresActiveTlsAndOnlyH3Alpn() {
        assertFalse(XdriveConfigValidator.usesH3(null, "h3"))
        assertFalse(XdriveConfigValidator.usesH3("", "h3"))
        assertFalse(XdriveConfigValidator.usesH3(AppConfig.TLS, "h3,h2"))
        assertTrue(XdriveConfigValidator.usesH3(AppConfig.TLS, " h3, "))
    }

    @Test
    fun finalMaskFollowsTheH3AndGoogleDriveLimits() {
        val brutal = """{"quicParams":{"congestion":"brutal"}}"""
        assertTrue(XdriveConfigValidator.isValidFinalMask(brutal, h3 = false, googleDrive = false))
        assertFalse(XdriveConfigValidator.isValidFinalMask(brutal, h3 = true, googleDrive = false))
        val fragment = """{"udp":[{"type":"fragment"}]}"""
        assertFalse(XdriveConfigValidator.isValidFinalMask(fragment, h3 = true, googleDrive = true))
        val noise = """{"udp":[{"type":"noise"}]}"""
        assertTrue(XdriveConfigValidator.isValidFinalMask(noise, h3 = true, googleDrive = true))
    }

    @Test
    fun secretsKeepQuotedCommasAndEmptyPositions() {
        assertEquals(
            listOf("access", "secret,with,commas", "token\"suffix"),
            XdriveConfigValidator.parseSecrets("access, \"secret,with,commas\", \"token\"\"suffix\"")
        )
        assertEquals(listOf("access", "", "token"), XdriveConfigValidator.parseSecrets("access, , token"))
        assertEquals(null, XdriveConfigValidator.parseSecrets("access\nsecret\ntoken"))
    }

    @Test
    fun googleDriveAndS3CredentialsRemainPositional() {
        assertTrue(XdriveConfigValidator.isValidGoogleDriveSecrets(listOf("id", "secret", "refresh")))
        assertFalse(XdriveConfigValidator.isValidGoogleDriveSecrets(listOf("id", "secret")))
        assertTrue(XdriveConfigValidator.isValidS3Secrets(listOf("access", "secret", "token")))
        assertFalse(XdriveConfigValidator.isValidS3Secrets(listOf("access", "", "token")))
    }
}
