package au.datacube.app.data.rag

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalComputeGateTest {
    @Test fun modelResidencyUsesHeadroomNotReasoningEffort() {
        val gib = 1024L * 1024 * 1024
        val speech = LocalComputeGate.Engine.SPEECH
        assertEquals(false, LocalComputeGate.canRetainCompeting(3*gib, gib/2, true, speech, false, 0))
        assertEquals(false, LocalComputeGate.canRetainCompeting(4*gib, gib, false, speech, true, 0))
        val chat = LocalComputeGate.Engine.CHAT
        val search = LocalComputeGate.Engine.EMBEDDING
        assertEquals(true,LocalComputeGate.canRetainCompeting(8*gib,2*gib,false,search,false,180L*1024*1024))
        assertEquals(true,LocalComputeGate.canRetainCompeting(8*gib,2*gib,false,chat,true,3*gib))
        assertEquals(false,LocalComputeGate.canRetainCompeting(8*gib,2*gib,false,chat,false,3*gib))
        assertEquals(false,LocalComputeGate.canRetainCompeting(4*gib,3*gib,false,search,false,0))
        assertEquals(false,LocalComputeGate.canRetainCompeting(8*gib,4*gib,true,search,true,0))
        assertEquals(false,LocalComputeGate.canRetainCompeting(8*gib,gib,false,search,true,0))
    }

    @Test fun backgroundCannotEnterBetweenInteractiveRetrievalAndGeneration() = runBlocking {
        val retrievalDone = CompletableDeferred<Unit>()
        val continueRequest = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val request = launch(start = CoroutineStart.UNDISPATCHED) {
            LocalComputeGate.interactiveRequest {
                LocalComputeGate.admit(interactive = true) { order += "retrieval" }
                retrievalDone.complete(Unit)
                continueRequest.await()
                LocalComputeGate.admit(interactive = true) { order += "generation" }
            }
        }
        retrievalDone.await()
        val background = launch(start = CoroutineStart.UNDISPATCHED) {
            LocalComputeGate.admit(interactive = false) { order += "background" }
        }
        assertEquals(listOf("retrieval"), order)
        continueRequest.complete(Unit)
        request.join()
        background.join()
        assertEquals(listOf("retrieval", "generation", "background"), order)
    }

    @Test fun cancelledInteractiveReservationDoesNotBlockBackground() = runBlocking {
        val request = launch(start = CoroutineStart.UNDISPATCHED) {
            LocalComputeGate.interactiveRequest { kotlinx.coroutines.awaitCancellation() }
        }
        request.cancel()
        request.join()
        val result = kotlinx.coroutines.withTimeout(1000) {
            LocalComputeGate.admit(interactive = false) { "available" }
        }
        assertEquals("available", result)
    }

    @Test fun backgroundWakesAfterLastNestedReservationAndCancellation() = runBlocking {
        val releaseOuter = CompletableDeferred<Unit>()
        val releaseInner = CompletableDeferred<Unit>()
        val outer = launch(start = CoroutineStart.UNDISPATCHED) {
            LocalComputeGate.interactiveRequest { releaseOuter.await() }
        }
        val inner = launch(start = CoroutineStart.UNDISPATCHED) {
            LocalComputeGate.interactiveRequest { releaseInner.await() }
        }
        val entered = CompletableDeferred<Unit>()
        val background = launch(start = CoroutineStart.UNDISPATCHED) {
            LocalComputeGate.admit(interactive = false) { entered.complete(Unit) }
        }
        assertEquals(false, entered.isCompleted)
        releaseOuter.complete(Unit)
        outer.join()
        assertEquals(false, entered.isCompleted)
        inner.cancel()
        inner.join()
        kotlinx.coroutines.withTimeout(1000) { entered.await() }
        background.join()
        assertEquals(false, LocalComputeGate.interactivePending())
    }

    @Test fun queuedInteractiveRequestPrecedesWaitingBackgroundWork() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val existing = launch(start = CoroutineStart.UNDISPATCHED) {
            LocalComputeGate.admit(interactive = false) { entered.complete(Unit); release.await() }
        }
        entered.await()
        val background = launch(start = CoroutineStart.UNDISPATCHED) {
            LocalComputeGate.admit(interactive = false) { order += "background" }
        }
        val foreground = launch(start = CoroutineStart.UNDISPATCHED) {
            LocalComputeGate.admit(interactive = true) { order += "foreground" }
        }
        release.complete(Unit)
        existing.join(); background.join(); foreground.join()
        assertEquals(listOf("foreground", "background"), order)
    }

    @Test fun foregroundDigestCanWaitForBackgroundCheckpointOwner() = runBlocking {
        val owner = kotlinx.coroutines.sync.Mutex()
        val acquired = CompletableDeferred<Unit>()
        val continueBackground = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val background = launch(start = CoroutineStart.UNDISPATCHED) {
            owner.withLock {
                acquired.complete(Unit)
                continueBackground.await()
                LocalComputeGate.admit(interactive = false) { order += "saved digest" }
            }
        }
        acquired.await()
        kotlinx.coroutines.withTimeout(1000) {
            LocalComputeGate.interactiveRequest {
                continueBackground.complete(Unit)
                LocalComputeGate.outsideInteractiveReservation {
                    owner.withLock {
                        LocalComputeGate.admit(interactive = true) { order += "foreground digest" }
                    }
                }
                assertEquals(true, LocalComputeGate.interactivePending())
            }
        }
        background.join()
        assertEquals(listOf("saved digest", "foreground digest"), order)
        assertEquals(false, LocalComputeGate.interactivePending())
    }

    @Test fun cancellationWhileYieldedRestoresReservationExactlyOnce() = runBlocking {
        val yielded = CompletableDeferred<Unit>()
        val request = launch(start = CoroutineStart.UNDISPATCHED) {
            LocalComputeGate.interactiveRequest {
                LocalComputeGate.outsideInteractiveReservation {
                    yielded.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
            }
        }
        yielded.await()
        assertEquals(false, LocalComputeGate.interactivePending())
        request.cancel()
        request.join()
        assertEquals(false, LocalComputeGate.interactivePending())
        assertEquals("available", kotlinx.coroutines.withTimeout(1000) {
            LocalComputeGate.admit(interactive = false) { "available" }
        })
    }

    @Test fun heavyweightJobsNeverOverlap() = runBlocking {
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        coroutineScope {
            repeat(12) {
                launch(Dispatchers.Default) {
                    LocalComputeGate.mutex.withLock {
                        val count = active.incrementAndGet()
                        peak.updateAndGet { maxOf(it, count) }
                        try { delay(5) } finally { active.decrementAndGet() }
                    }
                }
            }
        }
        assertEquals(1, peak.get())
        assertEquals(0, active.get())
    }
}
