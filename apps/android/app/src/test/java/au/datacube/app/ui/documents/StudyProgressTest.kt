package au.datacube.app.ui.documents

import org.junit.Assert.*
import org.junit.Test

class StudyProgressTest {
    @Test fun keepAnswersWithinTheDocumentUntilReplacementOrDisposal() {
        val id = "progress-fixture"
        fun session() = GeneratedStudySessions.get(id, GeneratedStudyMode.PRACTICE)
        val questions = listOf(GeneratedPracticeQuestion("What?", "Example", "Source", 1, "Topic"))
        try {
            session().review(questions)
            val first = session().practiceProgress
            first.answers.value = mapOf(0 to "My answer")
            first.showReference.value = true
            GeneratedStudySessions.get(id, GeneratedStudyMode.NOTES)
            assertEquals("My answer", session().practiceProgress.answers.value[0])
            assertTrue(session().practiceProgress.showReference.value)
            session().review(questions)
            assertTrue(session().practiceProgress.answers.value.isEmpty())
            assertFalse(session().practiceProgress.showReference.value)
            session().practiceProgress.answers.value = mapOf(0 to "Another answer")
            GeneratedStudySessions.clear(id)
            assertTrue(session().practiceProgress.answers.value.isEmpty())
            assertTrue(session().practiceSet.isEmpty())
        } finally {
            GeneratedStudySessions.clear(id)
        }
    }

    @Test fun preserveNotationAndRejectPlaceholderQuestions() {
        assertEquals("items[2] = 2**3.", StudyFormat.clean("items[2] = 2**3 [1]."))
        assertEquals("Use 2**3 and ____", StudyFormat.plain("**Use** 2**3 and ____"))
        assertEquals("____ and reinforcement", StudyFormat.blankTerm("Force and reinforcement", "force"))
        assertTrue(StudyFormat.records("Q: [Question]\nA: [Answer]\nSource: 1", 1).isEmpty())
        assertTrue(StudyFormat.records("Q: Why?\nA: Because.\nSource: 2", 1).isEmpty())
        assertEquals("What is ____?", StudyFormat.records(
            "**Question:** What is ____?\n**Answer:** Mass\nSource: [1]", 1).single()["QUESTION"])
    }
}
