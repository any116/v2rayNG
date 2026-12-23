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
    fun legacyNegativePoolSizeBecomesZeroAndInvalidValuesUseDefault() {
        assertEquals(0, MultiplexPolicy.legacyConcurrency("-1"))
        assertEquals(0, MultiplexPolicy.legacyConcurrency("0"))
        assertEquals(1024, MultiplexPolicy.legacyConcurrency("1024"))
        listOf(null, "bad", "-2", "1025").forEach {
            assertEquals(8, MultiplexPolicy.legacyConcurrency(it))
        }
    }

    @Test
    fun nodeOverrideWinsOverGlobalDefaultAndCanDisableIt() {
        val node = profile()
        assertNull(MultiplexPolicy.resolve(node, false, defaults))
        assertEquals(defaults, MultiplexPolicy.resolve(node, true, defaults))
        node.multiplex = ProfileMultiplex(0, 0)
        assertNull(MultiplexPolicy.resolve(node, true, defaults))
        node.multiplex = ProfileMultiplex(0, 16, "allow")
        assertEquals(node.multiplex, MultiplexPolicy.resolve(node, false, defaults))
    }

    @Test
    fun onlyVlessAndVmessSupportMultiplex() {
        EConfigType.entries.filter { it != EConfigType.VLESS && it != EConfigType.VMESS }.forEach {
            val node = profile(it).apply { multiplex = defaults }
            assertNull(MultiplexPolicy.resolve(node, true, defaults))
        }
        assertEquals(defaults, MultiplexPolicy.resolve(profile(EConfigType.VMESS), true, defaults))
    }

    @Test
    fun xhttpDoesNotInheritGlobalMuxButAllowsExplicitNativeMultiplex() {
        val node = profile().apply { network = NetworkType.XHTTP.type }
        assertNull(MultiplexPolicy.resolve(node, true, defaults))
        node.multiplex = defaults
        assertEquals(defaults, MultiplexPolicy.resolve(node, false, defaults))
    }

    @Test
    fun nativeVisionDoesNotChangeInheritedOrCustomPoolSettings() {
        listOf("xtls-rprx-vision", "xtls-rprx-vision-udp443").forEach { flow ->
            val node = profile().apply { this.flow = flow }
            assertEquals(defaults, MultiplexPolicy.resolve(node, true, defaults))
            assertNull(MultiplexPolicy.resolve(node, false, defaults))
            node.multiplex = ProfileMultiplex(16, 0, "allow")
            assertEquals(node.multiplex, MultiplexPolicy.resolve(node, false, defaults))
        }
    }

    @Test
    fun editorInheritedPreviewMatchesRuntimeForTransportExceptions() {
        val editorDefaults = ProfileMultiplexData(8, 8, "reject")
        listOf(null, NetworkType.TCP.type, NetworkType.XHTTP.type, NetworkType.XDRIVE.type).forEach { network ->
            listOf(false, true).forEach { enabled ->
                val node = profile().apply { this.network = network }
                val expected = MultiplexPolicy.resolve(node, enabled, defaults)?.let {
                    ProfileMultiplexData(it.concurrency, it.xudpConcurrency, it.xudpProxyUDP443)
                }
                assertEquals(expected, MultiplexPolicy.resolve(node.configType, network, null, enabled, editorDefaults))
            }
        }
    }

    @Test
    fun xdriveAlwaysHasTcpPoolAndNeverSkipsUdp443() {
        val node = profile().apply { network = NetworkType.XDRIVE.type }
        assertEquals(ProfileMultiplex(128, 128), MultiplexPolicy.resolve(node, false, defaults))
        node.multiplex = ProfileMultiplex(0, 0, "skip")
        assertEquals(ProfileMultiplex(128, 0, "reject"), MultiplexPolicy.resolve(node, false, defaults))
        node.multiplex = ProfileMultiplex(256, 16, "allow")
        assertEquals(ProfileMultiplex(256, 128, "allow"), MultiplexPolicy.resolve(node, false, defaults))
    }

    @Test
    fun disabledPoolsAreOmittedAndRestoredInvalidPayloadCannotReachCore() {
        val node = profile().apply { multiplex = ProfileMultiplex(-1, 2000, "invalid") }
        assertEquals(defaults, MultiplexPolicy.resolve(node, false, defaults))
        node.multiplex = ProfileMultiplex(0, 0)
        assertNull(MultiplexPolicy.resolve(node, false, defaults))
    }
}
