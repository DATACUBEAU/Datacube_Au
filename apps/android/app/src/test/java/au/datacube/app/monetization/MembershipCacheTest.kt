package au.datacube.app.monetization

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class MembershipCacheTest {
    private val free = checkedMembership("free", null, "2026-12-31T07:33:00Z", true)
    private val paid = checkedMembership("pro", "2026-12-31T07:33:30Z", free.checkedAt, false)

    @Test fun sharesReadsWithoutExtendingDeadline() = runBlocking {
        var now = 0L
        var calls = 0
        val cache = MembershipCache { now }
        List(10) { async { cache.read { calls++; yield(); free } } }.awaitAll()
        assertEquals(1, calls)
        now = 299_999
        assertEquals(1L, cache.remaining(cache.read { error("early refresh") }))
        now++
        assertEquals(paid, cache.read { paid }.status)
        now += 30_000
        assertEquals(free, cache.read { free }.status)
    }

    @Test fun billingReturnIgnoresPrePaymentReadsAndFailures() = runBlocking {
        val cache = MembershipCache { 0L }
        cache.read { free }
        cache.invalidate()
        assertTrue(runCatching { cache.read { error("unavailable") } }.isFailure)
        cache.read { cache.invalidate(); free }
        assertEquals(paid, cache.read { paid }.status)
        assertEquals(free, MembershipCache { 0L }.read { free }.status)
    }
}
