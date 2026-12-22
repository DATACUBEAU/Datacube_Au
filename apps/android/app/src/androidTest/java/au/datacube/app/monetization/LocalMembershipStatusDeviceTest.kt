package au.datacube.app.monetization
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LocalMembershipStatusDeviceTest {
    private fun payload() = JSONObject()
        .put("userId", "account-a").put("plan", "pro")
        .put("entitlementEndsAt", "2027-01-01T00:00:00Z")
        .put("checkedAt", "2026-12-01T12:00:00Z")
        .put("checkoutEnabled", false).put("adsEnabled", false)
        .put("rewardsEnabled", false).put("cloudEnabled", false)
    @Test fun switchingFromPaidToFreeRequiresFreshMatchingEligibility() {
        val channel = DistributionAdChannel.WEBSITE
        val paid = payload().toString()
        val free = payload().put("userId", "account-b").put("plan", "free")
            .put("entitlementEndsAt", JSONObject.NULL).put("adsEnabled", true)
            .put("distribution", JSONObject().put("channel", "website").put("provider", "startio")
                .put("updateMode", "direct").put("adsEnabled", true)).toString()
        fun read(body: String, account: String) =
            LocalMembershipClient.parse(body, account, channel, native = true).nativeAllowed
        assertFalse(read(paid, "account-a"))
        assertTrue(runCatching { read(paid, "account-b") }.isFailure)
        assertTrue(read(free, "account-b"))
        assertTrue(runCatching { read(free, "account-a") }.isFailure)
        assertFalse(read(paid, "account-a"))
    }

    @Test fun nativeServingRequiresMatchingChannelFreePlanAndExplicitRequest() {
        val channel = DistributionAdChannel.WEBSITE
        val policy = JSONObject().put("channel","website").put("provider","startio")
            .put("updateMode","direct").put("adsEnabled",true)
        val status = payload().put("plan","free").put("adsEnabled",true).put("distribution",policy)
        fun read() = LocalMembershipClient.parse(status.toString(), "account-a", channel, native = true)
        assertTrue(read().nativeAllowed)
        assertTrue(runCatching { LocalMembershipClient.parse(status.toString(), "account-a", channel) }.isFailure)
        status.put("plan","pro")
        assertTrue(runCatching { read() }.isFailure)
        status.put("plan","free")
        policy.put("provider","admob")
        assertTrue(runCatching { read() }.isFailure)
    }
    @Test fun serverDistributionMustMatchCompiledChannelAndRemainDisabled() {
        for (channel in DistributionAdChannel.entries) {
            val expected = JSONObject()
                .put("channel", channel.name.lowercase(java.util.Locale.ROOT))
                .put("provider", channel.provider ?: JSONObject.NULL)
                .put("updateMode", when (channel) {
                    DistributionAdChannel.WEBSITE -> "direct"
                    DistributionAdChannel.OPPO -> "store"
                    DistributionAdChannel.DEVELOPMENT -> "none"
                }).put("adsEnabled", false)
            fun parse(policy: JSONObject) = LocalMembershipClient.parse(
                payload().put("distribution", policy).toString(), "account-a", channel)
            assertEquals("pro", parse(expected).plan)
            for ((key, value) in listOf("channel" to "other", "provider" to "other", "updateMode" to "other", "adsEnabled" to true)) {
                assertTrue(runCatching { parse(JSONObject(expected.toString()).put(key, value)) }.isFailure)
            }
            assertTrue(runCatching { parse(JSONObject(expected.toString()).apply { remove("provider") }) }.isFailure)
        }
    }
    @Test fun expiredPaidSnapshotsAreUnknownWithoutReinterpretingExistingRights() {
        val checked = "2026-12-01T12:00:00Z"
        for (plan in listOf("pro","promo_pro","premium")) {
            for (expiry in listOf("2026-12-01T11:59:59Z",checked)) {
                val raw = payload().put("plan",plan).put("entitlementEndsAt",expiry).toString()
                assertTrue(runCatching { LocalMembershipClient.parse(raw,"account-a") }.isFailure)
            }
            val valid = payload().put("plan",plan).put("entitlementEndsAt","2026-12-01T12:00:00.001Z")
            assertEquals(plan,LocalMembershipClient.parse(valid.toString(),"account-a").plan)
            val indefinite = payload().put("plan",plan).put("entitlementEndsAt",JSONObject.NULL)
            assertNull(LocalMembershipClient.parse(indefinite.toString(),"account-a").endsAt)
        }
        assertEquals("free",LocalMembershipClient.parse(payload().put("plan","free")
            .put("entitlementEndsAt",checked).toString(),"account-a").plan)
        assertEquals("admin",LocalMembershipClient.parse(payload().put("plan","admin")
            .put("entitlementEndsAt",JSONObject.NULL).toString(),"account-a").plan)
        for (key in listOf("checkedAt","entitlementEndsAt")) {
            assertTrue(runCatching { LocalMembershipClient.parse(payload().put(key,"invalid").toString(),"account-a") }.isFailure)
        }
    }

    @Test fun onlyMatchingAccountAndDisabledCommercialFlagsAreAccepted() {
        assertEquals("pro", LocalMembershipClient.parse(payload().toString(), "account-a").plan)
        assertTrue(runCatching { LocalMembershipClient.parse(payload().toString(), "account-b") }.isFailure)
        for (flag in listOf("checkoutEnabled", "adsEnabled", "rewardsEnabled", "cloudEnabled")) {
            assertTrue(runCatching { LocalMembershipClient.parse(payload().put(flag,true).toString(), "account-a") }.isFailure)
            val missing = payload().apply { remove(flag) }
            assertTrue(runCatching { LocalMembershipClient.parse(missing.toString(), "account-a") }.isFailure)
        }
        assertTrue(runCatching { LocalMembershipClient.parse(payload().put("plan","unknown").toString(), "account-a") }.isFailure)
    }
}
