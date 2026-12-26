package com.v2ray.ang.util

import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.dto.profile.ProfileMultiplexData
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MultiplexPolicyTest {
    private val defaults = ProfileMultiplex(8, 8, "reject")
    private fun profile(type: EConfigType = EConfigType.VLESS) = ProfileItem.create(type)

    @Test
    fun invalidPoolSizesAndReuseLimitsFallBackToDefaults() {
        assertEquals(0, MultiplexPolicy.maxInnerConns("0"))
        assertEquals(1024, MultiplexPolicy.maxInnerConns("1024"))
        listOf(null, "bad", "-1", "-2", "1025").forEach {
            assertEquals(8, MultiplexPolicy.maxInnerConns(it))
        }
        assertEquals(null, MultiplexPolicy.reuseTimes(""))
        assertEquals(null, MultiplexPolicy.reuseTimes("0"))
        assertEquals(null, MultiplexPolicy.reuseTimes("-1"))
        assertEquals(64, MultiplexPolicy.reuseTimes("64"))
    }

    @Test
    fun nodeOverrideWinsOverGlobalDefaultAndCanDisableIt() {
        val node = profile()
        assertNull(MultiplexPolicy.resolve(node, false, defaults))
        assertEquals(8, MultiplexPolicy.resolve(node, true, defaults)?.maxInnerConns)
        node.multiplex = ProfileMultiplex(0, 0)
        assertNull(MultiplexPolicy.resolve(node, true, defaults))
        node.multiplex = ProfileMultiplex(0, 16, "allow")
        val resolved = MultiplexPolicy.resolve(node, false, defaults)
        assertEquals(0, resolved?.maxInnerConns)
        assertEquals(16, resolved?.xudpMaxInnerConns)
        assertEquals("allow", resolved?.xudpProxyUDP443)
    }

    @Test
    fun onlyVlessAndVmessSupportMultiplex() {
        EConfigType.entries.filter { it != EConfigType.VLESS && it != EConfigType.VMESS }.forEach {
            val node = profile(it).apply { multiplex = defaults }
            assertNull(MultiplexPolicy.resolve(node, true, defaults))
        }
        assertEquals(8, MultiplexPolicy.resolve(profile(EConfigType.VMESS), true, defaults)?.maxInnerConns)
    }

    @Test
    fun xhttpDoesNotInheritGlobalMuxButAllowsExplicitNativeMultiplex() {
        val node = profile().apply { network = NetworkType.XHTTP.type }
        assertNull(MultiplexPolicy.resolve(node, true, defaults))
        node.multiplex = defaults
        assertEquals(8, MultiplexPolicy.resolve(node, false, defaults)?.maxInnerConns)
    }

    @Test
    fun visionDropsTheTcpPoolAndKeepsTheXudpPool() {
        listOf("xtls-rprx-vision", "xtls-rprx-vision-udp443").forEach { flow ->
            val node = profile().apply { this.flow = flow }
            // The inherited defaults still have an XUDP pool, so only that one survives.
            val inherited = MultiplexPolicy.resolve(node, true, defaults)
            assertEquals(0, inherited?.maxInnerConns)
            assertEquals(8, inherited?.xudpMaxInnerConns)
            assertNull(inherited?.maxReuseTimes)
            // A TCP-only override leaves nothing Xray would accept.
            node.multiplex = ProfileMultiplex(16, 0, "allow")
            assertNull(MultiplexPolicy.resolve(node, false, defaults))
            node.multiplex = ProfileMultiplex(16, 8, "allow", maxReuseTimes = 64)
            val custom = MultiplexPolicy.resolve(node, false, defaults)
            assertEquals(0, custom?.maxInnerConns)
            assertNull(custom?.maxReuseTimes)
            assertEquals(8, custom?.xudpMaxInnerConns)
        }
    }

    @Test
    fun reuseLimitsAreOmittedUntilTheUserSetsThem() {
        val node = profile().apply { multiplex = ProfileMultiplex(16, 16, "reject") }
        assertNull(MultiplexPolicy.resolve(node, false, defaults)?.maxReuseTimes)
        node.multiplex = ProfileMultiplex(16, 16, "reject", maxReuseTimes = 64, xudpMaxReuseTimes = 0)
        val resolved = MultiplexPolicy.resolve(node, false, defaults)
        assertEquals(64, resolved?.maxReuseTimes)
        // 0 means "keep Xray's 1024", which is expressed by leaving the field out.
        assertNull(resolved?.xudpMaxReuseTimes)
    }

    @Test
    fun editorInheritedPreviewMatchesRuntimeForTransportExceptions() {
        val editorDefaults = ProfileMultiplexData(8, 8, "reject")
        listOf(null, NetworkType.TCP.type, NetworkType.XHTTP.type, NetworkType.XDRIVE.type).forEach { network ->
            listOf(false, true).forEach { enabled ->
                listOf("", "xtls-rprx-vision").forEach { flow ->
                    val node = profile().apply {
                        this.network = network
                        this.flow = flow
                    }
                    val expected = MultiplexPolicy.resolve(node, enabled, defaults)?.let {
                        ProfileMultiplexData(
                            maxInnerConns = it.maxInnerConns ?: 0,
                            xudpMaxInnerConns = it.xudpMaxInnerConns ?: 0,
                            xudpProxyUDP443 = it.xudpProxyUDP443 ?: "reject",
                            maxReuseTimes = it.maxReuseTimes,
                            xudpMaxReuseTimes = it.xudpMaxReuseTimes
                        )
                    }
                    assertEquals(
                        expected,
                        MultiplexPolicy.resolve(node.configType, network, null, flow, enabled, editorDefaults)
                    )
                }
            }
        }
    }

    @Test
    fun xdriveAlwaysHasTcpPoolAndNeverSkipsUdp443() {
        val node = profile().apply { network = NetworkType.XDRIVE.type }
        val inherited = MultiplexPolicy.resolve(node, false, defaults)
        assertEquals(128, inherited?.maxInnerConns)
        assertEquals(128, inherited?.xudpMaxInnerConns)
        node.multiplex = ProfileMultiplex(0, 0, "skip")
        val off = MultiplexPolicy.resolve(node, false, defaults)
        assertEquals(128, off?.maxInnerConns)
        assertEquals(0, off?.xudpMaxInnerConns)
        assertEquals("reject", off?.xudpProxyUDP443)
        node.multiplex = ProfileMultiplex(256, 16, "allow")
        val custom = MultiplexPolicy.resolve(node, false, defaults)
        assertEquals(256, custom?.maxInnerConns)
        assertEquals(128, custom?.xudpMaxInnerConns)
        assertEquals("allow", custom?.xudpProxyUDP443)
    }

    @Test
    fun xdriveLeavesReuseLimitsToXray() {
        val node = profile().apply {
            network = NetworkType.XDRIVE.type
            multiplex = ProfileMultiplex(128, 128, "reject", maxReuseTimes = 32, xudpMaxReuseTimes = 32)
        }
        val resolved = MultiplexPolicy.resolve(node, false, defaults)
        assertNull(resolved?.maxReuseTimes)
        assertNull(resolved?.xudpMaxReuseTimes)
    }

    @Test
    fun disabledPoolsAreOmittedAndRestoredInvalidPayloadCannotReachCore() {
        val node = profile().apply { multiplex = ProfileMultiplex(-1, 2000, "invalid") }
        assertEquals(8, MultiplexPolicy.resolve(node, false, defaults)?.maxInnerConns)
        node.multiplex = ProfileMultiplex(0, 0)
        assertNull(MultiplexPolicy.resolve(node, false, defaults))
    }
}
