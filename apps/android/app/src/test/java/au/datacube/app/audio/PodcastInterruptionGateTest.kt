package au.datacube.app.audio

import org.junit.Assert.*
import org.junit.Test

class PodcastInterruptionGateTest {
    @Test fun confirmationPausesOnlyTheSelectedPodcast() {
        val gate = PodcastInterruptionGate()
        val first = Any()
        val second = Any()
        var firstPauses = 0
        var secondPauses = 0
        gate.install(first) { firstPauses++ }
        assertSame(first, gate.ticket())
        assertFalse(gate.canStartForeground())
        assertEquals(0, firstPauses)
        gate.install(second) { secondPauses++ }
        gate.clear(first) // delayed cleanup cannot clear the replacement
        assertFalse(gate.confirm(first))
        assertFalse(gate.canStartForeground())
        assertEquals(0, firstPauses)
        assertEquals(0, secondPauses)
        assertTrue(gate.confirm(second))
        assertEquals(1, secondPauses)
        assertNull(gate.ticket())
        assertTrue(gate.canStartForeground())
        assertTrue(gate.confirm(second))
        assertEquals(1, secondPauses)
    }
    @Test fun completedPodcastNeedsNoInterruption() {
        val gate = PodcastInterruptionGate()
        val ticket = Any()
        gate.install(ticket) { fail("Completed podcast must not pause again") }
        gate.clear(ticket)
        assertTrue(gate.confirm(ticket))
        assertNull(gate.ticket())
    }
}
