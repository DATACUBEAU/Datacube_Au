package au.datacube.app.data.rag

import org.junit.Assert.*
import org.junit.Test

class SemanticProgressPolicyTest {
    @Test fun duplicateOrRapidProgressIsCoalescedButCompletionIsImmediate() {
        assertFalse(SemanticProgressPolicy.shouldReport(20, 20, 10_000L, false))
        assertFalse(SemanticProgressPolicy.shouldReport(20, 21, 999L, false))
        assertTrue(SemanticProgressPolicy.shouldReport(20, 21, 1_000L, false))
        assertTrue(SemanticProgressPolicy.shouldReport(99, 100, 10L, true))
    }
}
