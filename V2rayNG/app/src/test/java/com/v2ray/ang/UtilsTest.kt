package com.v2ray.ang

import com.v2ray.ang.util.Utils
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class UtilsTest {

    @Test
    fun test_parseInt() {
        assertEquals(Utils.parseInt("1234"), 1234)
    }

    @Test
    fun test_isIpAddress() {
        assertFalse(Utils.isIpAddress("114.113.112.266"))
        assertFalse(Utils.isIpAddress("666.666.666.666"))
        assertFalse(Utils.isIpAddress("256.0.0.0"))
        assertFalse(Utils.isIpAddress("::ffff:127.0.0.0.1"))
        assertFalse(Utils.isIpAddress("baidu.com"))
        assertFalse(Utils.isIpAddress(""))

        assertTrue(Utils.isIpAddress("127.0.0.1"))
        assertTrue(Utils.isIpAddress("127.0.0.1:80"))
        assertTrue(Utils.isIpAddress("0.0.0.0/0"))
        assertTrue(Utils.isIpAddress("::1"))
        assertTrue(Utils.isIpAddress("[::1]:80"))
        assertTrue(Utils.isIpAddress("2605:2700:0:3::4713:93e3"))
        assertTrue(Utils.isIpAddress("[2605:2700:0:3::4713:93e3]:80"))
        assertTrue(Utils.isIpAddress("::ffff:192.168.173.22"))
        assertTrue(Utils.isIpAddress("[::ffff:192.168.173.22]:80"))
        assertTrue(Utils.isIpAddress("1::"))
        assertTrue(Utils.isIpAddress("::"))
        assertTrue(Utils.isIpAddress("::/0"))
        assertTrue(Utils.isIpAddress("10.24.56.0/24"))
        assertTrue(Utils.isIpAddress("2001:4321::1"))
        assertTrue(Utils.isIpAddress("240e:1234:abcd:12::6666"))
        assertTrue(Utils.isIpAddress("240e:1234:abcd:12::/64"))
    }

    @Test
    fun test_IsIpInCidr() {
        assertTrue(Utils.isIpInCidr("192.168.1.1", "192.168.1.0/24"))
        assertTrue(Utils.isIpInCidr("192.168.1.254", "192.168.1.0/24"))
        assertFalse(Utils.isIpInCidr("192.168.2.1", "192.168.1.0/24"))

        assertTrue(Utils.isIpInCidr("10.0.0.0", "10.0.0.0/8"))
        assertTrue(Utils.isIpInCidr("10.255.255.255", "10.0.0.0/8"))
        assertFalse(Utils.isIpInCidr("11.0.0.0", "10.0.0.0/8"))

        assertFalse(Utils.isIpInCidr("invalid-ip", "192.168.1.0/24"))
        assertFalse(Utils.isIpInCidr("192.168.1.1", "invalid-cidr"))
    }

    @Test
    fun pureIpAddressesRejectPortsAndMalformedCompression() {
        listOf(
            "::", "::1", "2001:db8::1", "1:2:3:4:5:6:7:8", "[2001:db8::1]",
            "::ffff:192.0.2.1", "::192.0.2.1", "1:2:3:4:5:6:192.0.2.1"
        ).forEach { assertTrue(Utils.isPureIpAddress(it), it) }
        listOf(
            "[::1]:443", "[::1]suffix", "[::1]]", "[::1", "::1]", "127.0.0.1:80",
            "2001:db8::/64", "1:2:3:4:5:6:7:8::", "::1:2:3:4:5:6:7:8", "1::2::3",
            ":::1", "1:2:3:4:5:6:7", "::ffff:999.0.0.1", "fe80::1%wlan0", "::１２"
        ).forEach { assertFalse(Utils.isPureIpAddress(it), it) }
    }

    @Test
    fun ipEndpointsAndCidrsValidateTheirEntireSuffix() {
        listOf("127.0.0.1:80", "[::1]:80", "[::ffff:192.168.1.1]:443", "::/128", "0.0.0.0/32")
            .forEach { assertTrue(Utils.isIpAddress(it), it) }
        listOf(
            "127.0.0.1:invalid", "127.0.0.1:65536", "[::1]:invalid", "[::1]:65536",
            "[::1]suffix", "127.0.0.1/33", "::1/129", "127.0.0.1/-1", "::1/64/1"
        ).forEach { assertFalse(Utils.isIpAddress(it), it) }
    }

    @Test
    fun subscriptionHttpExceptionsUseOnlyTheParsedHost() {
        listOf(
            "https://example.com/sub", "http://127.0.0.1/sub", "http://127.0.0.2:8080/sub",
            "http://192.168.1.1/sub", "http://10.0.0.1/sub", "http://172.16.0.1/sub"
        ).forEach { assertTrue(Utils.isValidSubUrl(it), it) }
        listOf(
            "http://example.com/sub?note=127.0.0.1", "http://example.com/127.0.0.1/sub",
            "http://127.0.0.1@example.com/sub", "http://127.0.0.1.example.com/sub",
            "http://example.com/sub#127.0.0.1", "http://8.8.8.8/sub", "https://",
            "ftp://127.0.0.1/sub", ""
        ).forEach { assertFalse(Utils.isValidSubUrl(it), it) }
        assertFalse(Utils.isValidSubUrl(null))
    }

    @Test
    fun test_coreDnsAddressIncludesTlsSchemes() {
        assertTrue(Utils.isCoreDNSAddress("tls://dns.example:853"))
        assertTrue(Utils.isCoreDNSAddress("tls+local://dns.example:853"))
        assertTrue(Utils.isCoreDNSAddress("dot://dns.example:853"))
        assertTrue(Utils.isCoreDNSAddress("dot+local://dns.example:853"))
    }

}
