package au.datacube.app.ui.documents

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ExamMaterialTest {
    @Test fun evidenceUsesTheFullScaleAndDoesNotRewardMissingPapers() {
        val topic = ExamTopic("Force", "F=ma", 1, null, "Equation", 2, emptyList(), true)
        assertEquals(50, topic.evidencePercent(0))
        assertEquals(10, topic.copy(occurrences = 1).evidencePercent(4))
        val strong = topic.copy(kind = "Relationship", occurrences = 12, papers = listOf("A", "B"))
        assertEquals(100, strong.evidencePercent(2))
        assertEquals(77, strong.evidencePercent(3))
        assertEquals(100, strong.evidencePercent(0))
    }

    @Test fun bandsMatchTheDisplayedPercentage() {
        for (n in 0..100) {
            val expected = when (n) {
                in 0..39 -> ForecastBand.LOW
                in 40..69 -> ForecastBand.MEDIUM
                else -> ForecastBand.HIGH
            }
            assertEquals(expected, ForecastBand.forPercent(n))
        }
    }

    private val text = """
        ----- Page 1 -----
        Obi is a boy who walks to school every day.
        For example, a student buys a concert ticket.
        Worked example: A trolley travels at a constant speed.
        Inertia is the tendency of an object to resist changes in motion.
        Momentum is the product of mass and velocity.
        ----- Page 2 -----
        Acceleration is the rate of change of velocity with time.
        Friction is the force opposing motion between surfaces.
        Energy is the capacity to do work.
        Density is the mass of a substance per unit volume.
        ----- Page 3 -----
        Force = mass × acceleration
    """.trimIndent()

    @Test fun rejectUnsupportedWages() {
        val q = GeneratedPracticeQuestion("What is the opportunity cost of the shift?", "₦6,000 in wages.",
            "The opportunity cost of the shift is ₦6,000 in wages.", 1, "Economics")
        assertTrue(ExamMaterial.supported(q))
        assertFalse(ExamMaterial.supported(q.copy(modelAnswer = "₦90,000 in wages.")))
        assertFalse(ExamMaterial.supported(q.copy(prompt = "Fill in the blank. The wages are ____.")))
    }

    @Test fun symbolsAndFreshNumericalProblems() = runBlocking {
        val equations = "F = ma\np = mv\nV = IR\nP = VI\nW = Fd\nP = F/A\nρ = m/V"
        repeat(20) {
            val set = ChoicePractice.bank(File("missing"), equations, "All topics", "OBJ")
            assertEquals(7, set.size)
            for (q in set) {
                val inputs = Regex("[0-9]+").findAll(q.prompt).map { it.value.toInt() }.toList()
                val expected = if ('/' in q.reference) inputs[0] / inputs[1] else inputs[0] * inputs[1]
                assertEquals(expected, q.modelAnswer.substringBefore(' ').toInt())
                assertEquals(4, q.options.distinct().size)
                assertTrue(q.modelAnswer in q.options)
            }
        }
    }

    @Test fun longPaperMatchesOverlappingTopicsAtEndOncePerPaper() = runBlocking {
        val notes = "Energy is the capacity to do work.\nKinetic energy is the energy of an object in motion."
        val paper = ExamPaper("A", "a ".repeat(249990) + "KINETIC-energy")
        val other = ExamPaper("B", "Energy, energy, energy.")
        val topics = ExamMaterial.scan(File("missing"), notes, listOf(paper, paper, other))
        assertEquals(listOf("A", "B"), topics.single { it.name == "Energy" }.papers)
        assertEquals(listOf("A"), topics.single { it.name == "Kinetic energy" }.papers)
    }

    @Test fun pastPapersAndExamples() = runBlocking {
        val paper = ExamPaper("2024", "other ".repeat(5000) + "Explain friction.")
        val topics = ExamMaterial.scan(File("missing"), text, listOf(paper, paper, ExamPaper("2025", "Describe friction.")))
        assertEquals("Friction", topics.first().name)
        assertEquals(2, topics.first().papers.size)
        assertEquals(2, topics.first().page)
        assertTrue(topics.none { it.evidence.contains("Obi") || it.evidence.contains("example") })
        assertEquals(7, topics.size)
    }

    @Test fun mixedMarksAndTiming() = runBlocking {
        val set = ChoicePractice.bank(File("missing"), text, "All topics", "Mixed")
        assertTrue(set.none { "____" in it.prompt || "Obi" in it.prompt })
        assertTrue(set.any { it.options.size == 4 } && set.any { it.options.isEmpty() })
        val answers = set.indices.associateWith { if (set[it].options.isEmpty()) "essay" else set[it].modelAnswer }
        val result = ChoicePractice.score(set, answers)
        assertEquals(100, result.percent)
        assertEquals(set.count { it.options.isNotEmpty() }, result.total)
        assertTrue(ChoicePractice.retry(set, answers).isEmpty())
        val theory = ChoicePractice.bank(File("missing"), text, "All topics", "Theory")
        assertTrue(theory.size == 7 && theory.all { it.options.isEmpty() })
        val obj = ChoicePractice.bank(File("missing"), text, "All topics", "OBJ")
        assertTrue(obj.isNotEmpty() && obj.all { it.options.distinct().size == 4 && it.modelAnswer in it.options })
        val force = obj.single { it.page == 3 }
        val values = Regex("[0-9]+").findAll(force.prompt).map { it.value.toInt() }.toList()
        assertEquals("${values[0] * values[1]} N", force.modelAnswer)
    }
}
