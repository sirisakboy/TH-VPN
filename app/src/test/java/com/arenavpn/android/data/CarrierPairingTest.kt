package com.arenavpn.android.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CarrierPairingTest {
    private val server = VpnServer("s", "Node", "Thailand", "th", "Bangkok", "vpn.example.com", 443,
        uuid = "private-account", password = "private-password", networkType = "ws", tlsMode = "tls", wsPath = "/private-route")
    private val tweak = CarrierTweak("true-id", "TrueID", "TrueMove", "", bugHostSni = "trueid.net", wsHostHeader = "cms.dmpcdn.com",
        customPayload = "GET / HTTP/1.1[crlf]Host: cms.dmpcdn.com[crlf]X-Online-Host: trueid.net[crlf][crlf]")

    @Test fun carrierTlsStillAuthenticatesTheServer() {
        val json = JSONObject(VpnConfigParser.buildXrayJsonConfig(server, tweak))
        val tls = json.getJSONArray("outbounds").getJSONObject(0)
            .getJSONObject("streamSettings").getJSONObject("tlsSettings")
        assertFalse(tls.getBoolean("allowInsecure"))
        assertEquals("trueid.net", tls.getString("serverName"))
    }

    @Test fun whatsappScreenshotCatalogIsExactAndSeparateFromTrueId() {
        val expected = listOf("api.whatsapp.com", "b.whatsapp.com", "www.whatsapp.com",
            "event.whatsapp.com", "call.whatsapp.com", "wa.me", "v.whatsapp.com",
            "whatsapp.com", "chat.whatsapp.com")
        assertEquals(expected, CarrierHostCatalog.hosts("true-whatsapp"))
        val whatsapp = tweak.copy(id = "true-whatsapp", bugHostSni = "www.whatsapp.com",
            wsHostHeader = "www.whatsapp.com", customPayload = "")
        val plan = CarrierPairing.plan(server, listOf(server), whatsapp)
        assertTrue(plan.map { it.tweak.bugHostSni }.containsAll(expected))
        assertTrue(plan.all { it.tweak.bugHostSni in expected && it.tweak.wsHostHeader in expected })
        assertFalse(plan.any { it.tweak.bugHostSni.contains("trueid") })
        assertTrue(plan.all { it.server.uuid == server.uuid && it.server.port == server.port })
    }

    @Test fun screenshotCatalogPreservesWwwAsADistinctExactHostname() {
        assertEquals(29, CarrierHostCatalog.trueIdScreenshotHosts.size)
        assertEquals(29, CarrierHostCatalog.trueIdScreenshotHosts.distinct().size)
        assertTrue("www.trueid.net" in CarrierHostCatalog.trueIdScreenshotHosts)
        assertTrue("trueid.net" in CarrierHostCatalog.trueIdScreenshotHosts)
        assertTrue("ttid.co" in CarrierHostCatalog.trueIdScreenshotHosts)
        assertTrue("trueid.onelink.me" in CarrierHostCatalog.trueIdScreenshotHosts)
    }

    @Test fun replacingOldPayloadDoesNotAccidentallyDoubleWww() {
        val updated = CarrierPairing.withExactHost(tweak, "www.trueid.net")
        assertEquals("www.trueid.net", updated.bugHostSni)
        assertEquals("www.trueid.net", updated.wsHostHeader)
        assertFalse(updated.customPayload.contains("www.www."))
        assertTrue(updated.customPayload.contains("Host: www.trueid.net[crlf]"))
        assertTrue(updated.customPayload.contains("X-Online-Host: www.trueid.net[crlf]"))
    }

    @Test fun planIsFiniteAndCoversAllScreenshotHostsBeforeBudgetRunsOut() {
        val nodes = (1..12).map { server.copy(id = "s$it", host = "vpn$it.example.com") }
        val plan = CarrierPairing.plan(nodes.first(), nodes, tweak)
        assertTrue(plan.size <= CarrierPairing.MAX_ATTEMPTS)
        assertTrue(plan.map { it.server.id }.distinct().size <= CarrierPairing.MAX_SERVERS)
        assertEquals(plan.size, plan.distinctBy { it.key }.size)
        assertTrue(plan.map { it.tweak.bugHostSni }.containsAll(CarrierHostCatalog.trueIdScreenshotHosts))
        assertTrue(plan.all { it.server.port == 443 && it.server.uuid == server.uuid && it.server.password == server.password && it.server.wsPath == server.wsPath })
    }

    @Test fun rememberedPairIsFirstButNotAssumedConnected() {
        val plan = CarrierPairing.plan(server, listOf(server), tweak, "s", "www.trueid.net")
        assertEquals("www.trueid.net", plan.first().tweak.bugHostSni)
        assertFalse(TunnelRoutes.passes(1024, 1))
    }

    @Test fun cachePreservesMixedLegacySniAndHostExactly() {
        val plan = CarrierPairing.plan(server, listOf(server), tweak, "s", "trueid.net", "cms.dmpcdn.com")
        assertEquals("trueid.net", plan.first().tweak.bugHostSni)
        assertEquals("cms.dmpcdn.com", plan.first().tweak.wsHostHeader)
    }

    @Test fun excludesRealityAndUnknownPortGuesses() {
        val reality = server.copy(tlsMode = "reality")
        assertTrue(CarrierPairing.plan(reality, listOf(reality), tweak).isEmpty())
        val ws80 = server.copy(port = 80, tlsMode = "")
        assertTrue(CarrierPairing.plan(ws80, listOf(ws80), tweak).all { it.server.port == 80 })
    }

    @Test fun ignoresUnreviewedCachedHostsAndRejectsInjection() {
        val plan = CarrierPairing.plan(server, listOf(server), tweak, "s", "unreviewed.example.com")
        assertFalse(plan.any { it.tweak.bugHostSni == "unreviewed.example.com" })
        try { CarrierPairing.withExactHost(tweak, "www.trueid.net\r\nInjected: yes"); fail("Expected rejection") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun xrayKeepsExactHostAndOriginalAccountAndPort() {
        val exact = CarrierPairing.withExactHost(tweak, "www.trueid.net")
        val root = JSONObject(VpnConfigParser.buildXrayJsonConfig(server, exact))
        val outbound = root.getJSONArray("outbounds").getJSONObject(0)
        val transport = outbound.getJSONObject("streamSettings")
        assertEquals("www.trueid.net", transport.getJSONObject("tlsSettings").getString("serverName"))
        assertEquals("www.trueid.net", transport.getJSONObject("wsSettings").getJSONObject("headers").getString("Host"))
        assertEquals("/private-route", transport.getJSONObject("wsSettings").getString("path"))
        val node = outbound.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0)
        assertEquals(443, node.getInt("port"))
        assertEquals("private-account", node.getJSONArray("users").getJSONObject(0).getString("id"))
    }

    @Test fun promoCatalogSeparatesWhatsappFromViberAndDoesNotInventUssd() {
        val wa = PromoHubData.simPromos.single { it.tweakIdToApply == "true-whatsapp" }
        val twitter = PromoHubData.simPromos.single { it.tweakIdToApply == "true-twitter" }
        assertTrue(wa.priceText.contains("54"))
        assertTrue(twitter.priceText.contains("54"))
        assertTrue(wa.ussdCode.isEmpty())
        assertTrue(twitter.ussdCode.isEmpty())
    }
}
