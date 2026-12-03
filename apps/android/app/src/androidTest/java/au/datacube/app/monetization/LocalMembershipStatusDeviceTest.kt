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
