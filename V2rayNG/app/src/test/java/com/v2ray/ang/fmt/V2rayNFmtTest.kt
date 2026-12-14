package com.v2ray.ang.fmt

import com.v2ray.ang.dto.share.V2rayNShareItem
import com.v2ray.ang.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class V2rayNFmtTest {

    @Test
    fun forwardReferencesAndDuplicateIdsKeepTheFirstChildRemark() {
        val accumulator = V2rayNFmt.Accumulator()
        val group = item("""
            {"IndexId":"group","ConfigType":101,"Remarks":"Group",
             "ProtoExtraObj":{"ChildItems":"child","SubChildItems":"self"}}
        """)
        val child = item("""{"IndexId":"child","ConfigType":6,"Remarks":"edge.node"}""")
        assertTrue(accumulator.add(group))
        assertTrue(accumulator.add(child))
        assertFalse(accumulator.add(item("""{"IndexId":"child","ConfigType":6,"Remarks":"duplicate"}""")))

        val profiles = listOf(group, child).map { checkNotNull(accumulator.profile(it, "subA")) }
        assertEquals(2, profiles.size)
        assertEquals("subA", profiles.first().policyGroupSubscriptionId)
        assertEquals("^(${Regex.escape("edge.node")})$", profiles.first().policyGroupFilter)
        assertEquals("edge.node", profiles.last().remarks)
    }

    @Test
    fun proxyChainUsesChildReferenceOrderWhenProfilesAreEmittedLazily() {
        val accumulator = V2rayNFmt.Accumulator()
        val chain = item("""
            {"IndexId":"chain","ConfigType":102,"Remarks":"Chain",
             "ProtoExtraObj":{"ChildItems":"second,first"}}
        """)
        accumulator.add(chain)
        accumulator.add(item("""{"IndexId":"first","ConfigType":6,"Remarks":"First"}"""))
        accumulator.add(item("""{"IndexId":"second","ConfigType":6,"Remarks":"Second"}"""))

        assertEquals("Second,First", accumulator.profile(chain, "subA")?.proxyChainProfiles)
    }

    @Test
    fun firstIdWithMissingRemarkIsNotOverwrittenByALaterDuplicate() {
        val accumulator = V2rayNFmt.Accumulator()
        val group = item("""
            {"IndexId":"group","ConfigType":101,"ProtoExtraObj":{"ChildItems":"child"}}
        """)
        accumulator.add(group)
        assertTrue(accumulator.add(item("""{"IndexId":"child","ConfigType":6}""")))
        assertFalse(accumulator.add(item("""{"IndexId":"child","ConfigType":6,"Remarks":"Later"}""")))

        assertNull(accumulator.profile(group, "subA"))
    }

    @Test
    fun legacySalamanderShareSelectsObfsExplicitly() {
        val profile = item("""
            {"ConfigType":7,"Address":"example.com","Port":443,
             "ProtoExtraObj":{"SalamanderPass":"secret"}}
        """).toProfileItem()

        assertEquals("salamander", profile.obfs)
        assertEquals("secret", profile.obfsPassword)
        assertEquals(null, profile.minPacketSize)
        assertEquals(null, profile.maxPacketSize)
        assertTrue(Hysteria2Fmt.toUri(profile).contains("obfs=salamander"))
    }

    private fun item(json: String): V2rayNShareItem = JsonUtil.fromJson(json, V2rayNShareItem::class.java)!!

    @Test
    fun unsupportedItemsDoNotReserveIdsOrCollapseAnonymousItems() {
        val index = V2rayNFmt.Accumulator()
        assertFalse(index.add(item("""{"IndexId":"a","ConfigType":-1}""")))
        assertTrue(index.add(item("""{"IndexId":"a","ConfigType":6,"Remarks":"A"}""")))
        assertTrue(index.add(item("""{"ConfigType":6,"Remarks":"B"}""")))
        assertTrue(index.add(item("""{"ConfigType":6,"Remarks":"C"}""")))
        val chain = item("""{"ConfigType":102,"ProtoExtraObj":{"ChildItems":"a,missing,a"}}""")
        assertEquals(null, index.profile(chain, "sub"))
        val wg = item("""{"ConfigType":9,"ProtoExtraObj":{"WgPublicKey":"peer"}}""")
        assertEquals("peer", wg.toProfileItem().publicKey)
    }

    @Test
    fun unsupportedTypesDoNotReserveIdsAndAnonymousItemsAreIndependent() {
        val accumulator = V2rayNFmt.Accumulator()
        assertFalse(accumulator.add(item("""{"IndexId":"a","ConfigType":999}""")))
        assertTrue(accumulator.add(item("""{"IndexId":"a","ConfigType":6}""")))
        assertTrue(accumulator.add(item("""{"ConfigType":6,"Remarks":"one"}""")))
        assertTrue(accumulator.add(item("""{"ConfigType":6,"Remarks":"two"}""")))
        val wg = item("""{"ConfigType":9,"PublicKey":"old","ProtoExtraObj":{"WgPublicKey":"peer"}}""")
        assertEquals("peer", wg.toProfileItem().publicKey)
    }

    @Test
    fun missingMembersDoNotShortenProxyChains() {
        val accumulator = V2rayNFmt.Accumulator()
        accumulator.add(item("""{"IndexId":"a","ConfigType":6,"Remarks":"A"}"""))
        accumulator.add(item("""{"IndexId":"c","ConfigType":6,"Remarks":"C"}"""))
        val chain = item("""{"ConfigType":102,"ProtoExtraObj":{"ChildItems":"a,b,c"}}""")
        assertNull(accumulator.profile(chain, "sub"))
    }

    @Test
    fun customSharesWithoutRawContentDoNotReserveIds() {
        val accumulator = V2rayNFmt.Accumulator()
        val custom = item("""{"IndexId":"a","ConfigType":2,"Remarks":"Custom"}""")
        assertFalse(accumulator.add(custom))
        assertNull(accumulator.profile(custom, "sub"))
        assertTrue(accumulator.add(item("""{"IndexId":"a","ConfigType":6,"Remarks":"Valid"}""")))
    }

    @Test
    fun filteredChildrenCannotLeaveAnExplicitGroupOrChainPartiallyResolved() {
        val accumulator = V2rayNFmt.Accumulator(Regex("Keep"))
        assertTrue(accumulator.add(item("""{"IndexId":"a","ConfigType":6,"Remarks":"Keep A"}""")))
        assertFalse(accumulator.add(item("""{"IndexId":"b","ConfigType":6,"Remarks":"Drop B"}""")))
        for (type in listOf(101, 102)) {
            val parent = item("""{"ConfigType":$type,"Remarks":"Keep parent","ProtoExtraObj":{"ChildItems":"a,b"}}""")
            assertTrue(accumulator.add(parent))
            assertNull(accumulator.profile(parent, "sub"))
        }
    }

    @Test
    fun aProxyChainCannotUseAComplexChildOrDuplicateHop() {
        val accumulator = V2rayNFmt.Accumulator()
        accumulator.add(item("""{"IndexId":"a","ConfigType":6,"Remarks":"A"}"""))
        accumulator.add(item("""{"IndexId":"b","ConfigType":101,"Remarks":"Group"}"""))
        val complex = item("""{"ConfigType":102,"ProtoExtraObj":{"ChildItems":"a,b"}}""")
        val repeated = item("""{"ConfigType":102,"ProtoExtraObj":{"ChildItems":"a,a"}}""")
        assertNull(accumulator.profile(complex, "sub"))
        assertNull(accumulator.profile(repeated, "sub"))
    }
}
