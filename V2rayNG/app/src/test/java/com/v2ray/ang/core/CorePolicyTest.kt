package com.v2ray.ang.core

import android.content.Context
import com.google.gson.JsonObject
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.inMemoryDatabase
import com.v2ray.ang.data.profile
import com.v2ray.ang.data.subscription
import com.v2ray.ang.dto.core.OutboundTrafficStat
import com.v2ray.ang.dto.core.V2rayConfig.RoutingBean.RulesBean
import com.v2ray.ang.enums.profile.EConfigType
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

internal class CorePolicyTest {
    @Test
    fun missingExplicitHopInvalidatesTheWholeChain() = runTest {
        val db = inMemoryDatabase()
        try {
            db.subscriptionDao().upsert(subscription("group"))
            val chain = profile("chain", type = EConfigType.PROXYCHAIN, subscriptionId = "group")
                .copy(proxyChainProfiles = "entry,middle,exit")
            val dao = db.profileDao()
            dao.upsertAll(listOf(chain) + listOf("entry", "middle", "exit").map {
                profile(it, subscriptionId = "group")
            })
            suspend fun plan() = CoreConfigContextBuilder.build(
                mock<Context>(), chain.guid, dao, db.subscriptionDao(), db.routingDao()
            )
            val hops = checkNotNull(plan()).resolvedOutbounds.single().resolvedProfiles
            assertEquals(listOf("exit", "middle", "entry"), hops.map { it.guid })
            dao.deleteProfiles(listOf("middle"))
            assertNull(plan())
        } finally {
            db.close()
        }
    }

    @Test
    fun invalidPortsAreRejectedBeforeProtocolConversion() {
        listOf(null, "", "abc", "0", "65536").forEach { port ->
            assertNull(CoreOutboundBuilder.convert(profile("bad", port = port)))
        }
    }

    @Test
    fun missingCustomTargetFallsBackToThePrimaryBalancer() {
        val rule = RulesBean(outboundTag = "missing")
        CoreConfigManager.resolveRoutingTarget(rule, emptySet(), mapOf(AppConfig.TAG_PROXY to AppConfig.TAG_BALANCER))
        assertNull(rule.outboundTag)
        assertEquals(AppConfig.TAG_BALANCER, rule.balancerTag)
        val ordinary = RulesBean(outboundTag = "missing")
        CoreConfigManager.resolveRoutingTarget(ordinary, emptySet(), emptyMap())
        assertEquals(AppConfig.TAG_PROXY, ordinary.outboundTag)
        assertNull(ordinary.balancerTag)
    }

    @Test
    fun unresolvedProcessDoesNotBecomeAnUnscopedRule() {
        val scoped = RulesBean(process = listOf("app"), port = "443")
        assertFalse(CoreConfigManager.resolveProcess(scoped, false) { error("unavailable") })
        assertFalse(CoreConfigManager.resolveProcess(scoped, true) { emptyList() })
        assertTrue(CoreConfigManager.resolveProcess(scoped, true) { listOf("42") })
        assertEquals(listOf("42"), scoped.process)
        assertTrue(CoreConfigManager.resolveProcess(RulesBean(), false) { error("unscoped") })
    }

    @Test
    fun customStatisticsOnlyChangeOwnedPolicyFields() {
        val json = JsonObject()
        val policy = JsonObject().apply { add("levels", JsonObject()) }
        json.add("policy", policy)
        CoreConfigManager.configureCustomStats(json, true)
        val system = policy.getAsJsonObject("system")
        assertTrue(system.get("statsOutboundUplink").asBoolean)
        assertTrue(system.get("statsOutboundDownlink").asBoolean)
        system.addProperty("other", 1)
        CoreConfigManager.configureCustomStats(json, false)
        assertTrue(policy.has("levels"))
        assertEquals(1, system.get("other").asInt)
        assertFalse(system.has("statsOutboundUplink"))
        assertFalse(system.has("statsOutboundDownlink"))
        assertFalse(json.has("stats"))
    }

    @Test
    fun trafficTagsRoundTripWithoutSplittingCounters() {
        val stats = parseOutboundTrafficStats(";v2;a%2Cb%3B%25%2B+%E4%B8%AD,uplink,42;direct,downlink,3;")
        assertEquals(listOf(OutboundTrafficStat("a,b;%+ 中", "uplink", 42L),
            OutboundTrafficStat("direct", "downlink", 3L)), stats)
        assertEquals(listOf(OutboundTrafficStat("a,b;c+%", "uplink", 5L)),
            parseOutboundTrafficStats("a,b;c+%,uplink,5;"))
    }
}
