package au.datacube.app.ui.documents

import org.junit.Assert.*
import org.junit.Test

class QuickReviewBuilderTest {
    @Test fun retainsOriginalQuestionsAndTheirPagesWithoutInventingAnswers() {
        val text = """
            ----- Page 2 -----
            1. What is DNA?
            2. Explain cellular respiration.
            ----- Page 7 -----
            3. Describe the function of mitochondria.
        """.trimIndent()
        val cards = QuickReviewBuilder.build(text)
        assertEquals(listOf(2, 2, 7), cards.map { it.page })
        assertEquals("What is DNA?", cards.first().prompt)
        assertTrue(cards.all { it.originalQuestion && it.prompt == it.source })
    }

    @Test fun notesBecomeSourceExactRecallCardsAndLimitIsFive() {
        val text = (1..9).joinToString("\n") { page ->
            "----- Page $page -----\nPhotosynthesis in plant group $page converts light energy into chemical energy."
        }
        val cards = QuickReviewBuilder.build(text)
        assertEquals(5, cards.size)
        assertEquals((1..5).toList(), cards.map { it.page })
        assertTrue(cards.all { !it.originalQuestion && it.prompt.contains("_____") && text.contains(it.source) })
    }

    @Test fun emptyOrUnfinishedTextDoesNotBecomeAQuestion() {
        assertTrue(QuickReviewBuilder.build("----- Page 1 -----\n").isEmpty())
        assertTrue(QuickReviewBuilder.build("----- Page 1 -----\nThis fragment has no complete sentence").isEmpty())
        assertTrue(QuickReviewBuilder.build(null).isEmpty())
    }
}
