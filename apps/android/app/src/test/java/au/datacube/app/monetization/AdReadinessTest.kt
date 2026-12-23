package au.datacube.app.monetization

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AdReadinessTest {
    @Test fun navigationSharesStartupAndWaitsForCallback() = runBlocking {
        val gate = AdReadiness()
        lateinit var ready: () -> Unit
        val first = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitReady { ready = it } }
        assertFalse(first.isCompleted)
        first.cancelAndJoin()
        val next = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitReady { error("duplicate init") } }
        assertFalse(next.isCompleted)
        ready()
        ready()
        assertTrue(next.await())
        assertTrue(gate.awaitReady { error("already initialized") })
    }

    @Test fun timeoutDoesNotLetLateCallbackUnlockRetry() = runBlocking {
        val gate = AdReadiness(500L)
        lateinit var stale: () -> Unit
        assertFalse(gate.awaitReady { stale = it })
        lateinit var current: () -> Unit
        val retry = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitReady { current = it } }
        stale()
        assertFalse(retry.isCompleted)
        current()
        assertTrue(retry.await())
    }

    @Test fun setupExceptionCanRecover() = runBlocking {
        val gate = AdReadiness()
        assertTrue(runCatching { gate.awaitReady { error("failed") } }.isFailure)
        assertTrue(gate.awaitReady { it() })
    }
}
