package au.datacube.app.monetization

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MembershipRetryTest {
    @Test fun rotatesRejectedTokenOnce() = runBlocking {
        val sent = mutableListOf<String>()
        val result = LocalMembershipClient.withSessionRetry("expired", { "fresh" }) {
            sent.add(it)
            if (it == "expired") throw LocalMembershipClient.MembershipUnauthorized()
            "premium"
        }
        assertEquals(listOf("expired", "fresh"), sent)
        assertEquals("premium", result)
    }

    @Test fun repeatedRejectionPropagates() = runBlocking {
        var attempts = 0
        val failure = runCatching {
            LocalMembershipClient.withSessionRetry<Unit>("old", { "new" }) {
                attempts++
                throw LocalMembershipClient.MembershipUnauthorized()
            }
        }.exceptionOrNull()
        assertTrue(failure is LocalMembershipClient.MembershipUnauthorized)
        assertEquals(2, attempts)
    }

    @Test fun unrelatedFailureDoesNotRotateTokens() = runBlocking {
        var rotations = 0
        val failure = runCatching {
            LocalMembershipClient.withSessionRetry<Unit>("old", { rotations++; "new" }) {
                error("unavailable")
            }
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(0, rotations)
    }
}
