package au.datacube.app.ui.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentNextStepPlannerTest {
    @Test fun completedDocumentSummarySuggestsConceptDiagram() {
        val next = DocumentNextStepPlanner.suggest(
            "Sum up this document", "The document covers three main ideas.", overview = true
        )
        assertEquals("Create a concept diagram", next?.label)
        assertTrue(next?.prompt?.contains("full uploaded document") == true)
    }

    @Test fun completedVisualSuggestsPracticeQuestions() {
        val next = DocumentNextStepPlanner.suggest(
            "Visualize this document", "Here is the map: [MAP] ... [/MAP]", overview = true
        )
        assertEquals("Create practice questions", next?.label)
    }

    @Test fun failedVisualSuggestsSimplerDiagramInsteadOfPretendingItRendered() {
        val next = DocumentNextStepPlanner.suggest(
            "Give me a visual presentation of this document",
            "[MAP] invalid\\nThe requested visual could not be rendered from this response.",
            overview = true
        )
        assertEquals("Try a simpler diagram", next?.label)
    }

    @Test fun ordinaryGroundedAnswerSuggestsVisualExplanation() {
        val next = DocumentNextStepPlanner.suggest(
            "Explain Newton's second law", "Net force equals mass times acceleration.", overview = false
        )
        assertEquals("Show a visual explanation", next?.label)
        assertTrue(next?.prompt?.contains("Newton's second law") == true)
    }

    @Test fun emptyAnswerHasNoNextAction() {
        assertNull(DocumentNextStepPlanner.suggest("Explain this", "", overview = false))
    }
}
