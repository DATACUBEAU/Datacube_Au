package au.datacube.app.data.rag
import org.junit.Assert.*
import org.junit.Test

class AuContextWindowTest {
    @Test fun automaticAndLargeRequestsKeepModelDefault() {
        val manual = AuRuntimeSettings(automatic = false, contextWindow = 4096)
        assertNull(AuRuntimeSettings(contextWindow = 4096).explicitContextWindow("Hello", AuEffort.FAST, false, false))
        assertEquals(4096, manual.explicitContextWindow("What is gravity?", AuEffort.FAST, false, false))
        assertNull(manual.explicitContextWindow("word ".repeat(4000), AuEffort.FAST, false, false))
        assertNull(manual.explicitContextWindow("Hello", AuEffort.FAST, true, false))
        assertNull(manual.explicitContextWindow("Hello", AuEffort.FAST, false, true))
        assertNull(manual.copy(contextWindow = 999).explicitContextWindow("Hello", AuEffort.FAST, false, false))
    }
}
