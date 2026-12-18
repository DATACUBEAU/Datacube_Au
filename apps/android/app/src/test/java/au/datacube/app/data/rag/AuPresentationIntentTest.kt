package au.datacube.app.data.rag

import org.junit.Assert.*
import org.junit.Test

class AuPresentationIntentTest {
    @Test fun explicitPresentationScopeAndVisualSelection() {
        val whole = requireNotNull(AuPresentationIntent.parse("Please create a presentation from this document @call:flow"))
        assertTrue(whole.wholeDocument)
        assertEquals("flow", whole.visual)
        val chapter = requireNotNull(AuPresentationIntent.parse("Create a presentation on chapter 5 @call:tree"))
        assertEquals("chapter 5", chapter.scope)
        assertFalse(chapter.wholeDocument)
        val embedded = requireNotNull(AuPresentationIntent.parse("Turn chapter 4 into a presentation"))
        assertEquals("chapter 4", embedded.scope)
        assertEquals("auto", embedded.visual)
        assertEquals("photosynthesis", AuPresentationIntent.parse("Prepare a slide deck about photosynthesis")?.scope)
        assertFalse(requireNotNull(AuPresentationIntent.parse("Visually teach chapter 3 of this document")).wholeDocument)
    }

    @Test fun ordinaryQuestionsAndSingleVisualRequestsRemainUnchanged() {
        assertNull(AuPresentationIntent.parse("What is a presentation?"))
        assertNull(AuPresentationIntent.parse("Draw a diagram of this document"))
        assertNull(AuPresentationIntent.parse("Summarize this document"))
        assertNull(AuPresentationIntent.parse("Explain photosynthesis @call:tree"))
    }
}
