package au.datacube.app.monetization

import org.junit.Assert.*
import org.junit.Test

class MembershipViewTest {
    private fun view(plan: String, enabled: Boolean) =
        MembershipView("a", LocalMembershipStatus(plan, null, "2026-12-28T00:00:00Z", enabled))

    @Test fun onlyMatchingEligibleFreeAccountCanRequest() {
        assertTrue(view("free", true).allowsAdsFor("a"))
        assertFalse(view("free", true).allowsAdsFor("b"))
        assertFalse(view("free", false).allowsAdsFor("a"))
        assertEquals("Free", view("free", false).label)
    }

    @Test fun neverDowngradeUnknownOrPaidToFree() {
        for (plan in listOf("pro", "premium", "promo_pro", "admin")) {
            assertEquals("Pro", view(plan, false).label)
            assertFalse(view(plan, true).allowsAdsFor("a"))
        }
        val offline = MembershipView("a", pending = "Offline")
        assertFalse(offline.allowsAdsFor("a"))
        assertEquals("Offline", offline.label)
        assertFalse(view("unknown", true).allowsAdsFor("a"))
    }
}
