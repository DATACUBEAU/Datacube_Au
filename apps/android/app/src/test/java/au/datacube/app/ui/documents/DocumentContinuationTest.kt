package au.datacube.app.ui.documents

import au.datacube.app.data.rag.AuContextBudget
import org.junit.Assert.*
import org.junit.Test

class DocumentContinuationTest {
    private val resume = DocumentContinuation
    private val sources = listOf("Biology 40 68", "Chemistry 65 71")
    private val table = "| Subject | First | Second |\n| :--- | ---: | --- |\n| Biology | 40"

    @Test fun detectsIncompleteRowsOnly() {
        assertTrue(resume.brokenRow(table))
        assertFalse(resume.brokenRow("$table | 68 |"))
        assertFalse(resume.brokenRow("$table | 68"))
        assertFalse(resume.brokenRow("Maybe,"))
        assertFalse(resume.brokenRow("a | b\n| c"))
        assertFalse(resume.brokenRow("~~~\n$table"))
    }

    @Test fun repairsInPlaceWithoutRepeatingPreviousCells() {
        assertEquals("$table | 68 |\n| Chemistry | 65 | 71 |",
            resume.merge(table, "| Biology | 40 | 68 |\n| Chemistry | 65 | 71 |", sources))
        assertEquals("$table | — |", resume.merge(table, "| Biology | 40 | — |", sources))
    }

    @Test fun retainsExistingMarksAndRejectsUnrelatedValues() {
        assertNull(resume.merge(table, "| Biology | 41 | 68 |", sources))
        assertNull(resume.merge(table, "| Biology | 40 | 71 |", sources))
        assertNull(resume.merge(table, "| Biology | 40 | 68 |\n| Biology | 40 | 68 |", sources))
        assertNull(resume.merge(table, "| Chemistry | 65 | 71 |", sources))
        assertNull(resume.merge(table, "Here is the table again", sources))
    }

    @Test fun keepsAppOwnedFootnoteLast() {
        val note = DocumentContinuation.OVERVIEW_NOTE
        assertTrue(resume.brokenRow(table + note))
        assertEquals("$table | 68 |$note", resume.merge(table + note, "| Biology | 40 | 68 |", sources))
    }

    @Test fun rejectsReplayAndEmptyAnswers() {
        assertNull(resume.merge(table, table, sources))
        assertNull(resume.merge(table, "[DONE]", sources))
        assertNull(resume.merge(table, " ", sources))
        assertNull(resume.merge("a".repeat(200), "a".repeat(200) + " more", sources))
    }

    @Test fun removesProseOverlap() {
        assertEquals("Read the final paragraph for details.",
            resume.merge("Read the final paragraph", "the final paragraph for details.", sources))
        assertEquals("Read the next section.", resume.merge("Read the next", "section.", sources))
    }

    @Test fun retainsSourceIndicesWithinBudget() {
        val prompt = requireNotNull(resume.prompt("Results", "start".repeat(2000) + "\n" + table,
            sources.map { it + " detail".repeat(2000) }, 1792))
        assertTrue(prompt.contains("[1] Biology 40"))
        assertTrue(prompt.contains("[2] Chemistry 65"))
        assertTrue(prompt.contains("| Biology | 40"))
        assertTrue(AuContextBudget.estimate(prompt) <= 1792)
    }

    @Test fun rejectsOverflowAndMissingEvidence() {
        assertNull(resume.prompt("Results", table, emptyList(), 1792))
        assertNull(resume.prompt("Results", table, sources, 12))
        assertFalse(resume.hasRoom("x".repeat(12000)))
        assertNull(resume.merge("Body", "x".repeat(12000), sources))
    }
}
