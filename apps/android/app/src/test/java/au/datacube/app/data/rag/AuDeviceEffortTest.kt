package au.datacube.app.data.rag

import org.junit.Assert.assertEquals
import org.junit.Test

class AuDeviceEffortTest {
    private val gib = 1024L * 1024L * 1024L

    @Test fun selectedEffortIsNeverSilentlyDowngradedByMemoryHeuristics() {
        for (effort in AuEffort.entries) {
            assertEquals(effort, effort.forMemory(2 * gib, 256L * 1024L * 1024L, true))
            assertEquals(effort, effort.forMemory(12 * gib, 8 * gib, false))
        }
    }

    @Test fun lowRamDoesNotSilentlyReduceGemmaThinkingBudget() {
        assertEquals(AuEffort.DEEP.thinkingTokens,
            AuEffort.DEEP.thinkingBudget("gemma-4-e2b", true))
    }
}
