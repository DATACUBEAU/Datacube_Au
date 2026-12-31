package au.datacube.app.monetization

import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class MembershipRecoveryTest {
    private val now = "2026-12-31T07:33:00.023411+00:00"
    private val free = checkedMembership("free", null, now, true)

    @Test fun recoversOutagesForMatchingFreeAccount() {
        for (failure in listOf(SocketTimeoutException(), MembershipHttpFailure(503))) {
            val result = resolveMembership({ throw failure }, { free })
            assertTrue(MembershipView("a", result).allowsAdsFor("a"))
            assertFalse(MembershipView("a", result).allowsAdsFor("b"))
        }
    }

    @Test fun preservesServerPolicyAndPaidPlans() {
        val disabled = checkedMembership("free", null, now, false)
        assertEquals(disabled, resolveMembership({ disabled }, { error("unexpected fallback") }))
        for (plan in listOf("pro", "premium", "promo_pro", "admin")) {
            val paid = resolveMembership({ throw SocketTimeoutException() }, { checkedMembership(plan, null, now, true) })
            assertFalse(paid.nativeAllowed)
            assertEquals("Pro", MembershipView("a", paid).label)
        }
    }

    @Test fun rejectsInvalidDataAndDoesNotRetryDenials() {
        for (failure in listOf(IllegalArgumentException(), MembershipHttpFailure(401),
            MembershipHttpFailure(403), MembershipHttpFailure(429), java.util.concurrent.CancellationException())) {
            assertEquals(failure, runCatching { resolveMembership({ throw failure }, { free }) }.exceptionOrNull())
        }
        assertTrue(runCatching { checkedMembership("unknown", null, now, true) }.isFailure)
        assertTrue(runCatching { checkedMembership("pro", "2025-10-01T00:00:00Z", now, true) }.isFailure)
        assertTrue(runCatching { resolveMembership({ throw SocketTimeoutException() }, { error("offline") }) }.isFailure)
    }
}
