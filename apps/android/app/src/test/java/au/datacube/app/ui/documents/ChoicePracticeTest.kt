package au.datacube.app.ui.documents

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class ChoicePracticeTest {
    private val evidence = listOf(
        "Gravity is the force attracting two objects towards each other.",
        "Inertia is the tendency of an object to resist changes in motion.",
        "Momentum is the product of the mass and velocity of an object.",
        "Friction is the force opposing motion between two surfaces.",
        "Acceleration is the change of velocity over a given time interval."
    ).mapIndexed { i,line -> SourceSnippet(line,i+1) }

    @Test fun fourDistinctChoicesWithSourceAndBalancedPositions() {
        val positions=mutableSetOf<Int>()
        repeat(30) { seed ->
            val quiz=ChoicePractice.build(evidence,5,"All topics",Random(seed))
            assertEquals(5,quiz.size)
            quiz.forEach { q ->
                assertEquals(4,q.options.map { it.lowercase() }.distinct().size)
                assertTrue(q.modelAnswer in q.options)
                assertEquals(evidence[requireNotNull(q.page)-1].text,q.reference)
                if (q.topic == "Application") {
                    val inputs = Regex("[0-9]+").findAll(q.prompt).map { it.value.toInt() }.toList()
                    assertEquals("${inputs[0] * inputs[1]} kg·m/s east", q.modelAnswer)
                } else assertTrue(q.reference.contains(q.modelAnswer))
                assertFalse(q.prompt.contains(q.modelAnswer,true))
                positions.add(q.options.indexOf(q.modelAnswer))
            }
        }
        assertEquals(setOf(0,1,2,3),positions)
    }

    @Test fun handlesLimitedEvidenceAndFocus() {
        assertTrue(ChoicePractice.build(emptyList(),5,"All topics").isEmpty())
        assertTrue(ChoicePractice.build(evidence,5,"Immunology").isEmpty())
        assertTrue(ChoicePractice.build(evidence.take(1),5,"All topics").isEmpty())
        assertEquals("Gravity",ChoicePractice.build(evidence,5,"Gravity").single().modelAnswer)
        val plants = ChoicePractice.build(listOf(SourceSnippet("Plants convert sunlight into energy through photosynthesis.",8))+evidence,5,"Plants")
        assertTrue(plants.none { "____" in it.prompt })
    }

    @Test fun wrongAndSkippedAreSeparateAndRetryExcludesCorrect() {
        val quiz=ChoicePractice.build(evidence,3,"All topics",Random(2))
        val answers=mapOf(0 to quiz[0].modelAnswer,1 to quiz[1].options.first { it!=quiz[1].modelAnswer })
        val result=ChoicePractice.score(quiz,answers)
        assertEquals(1,result.correct)
        assertEquals(1,result.skipped)
        assertEquals(1,result.incorrect)
        assertEquals(33,result.percent)
        assertEquals(quiz.drop(1).map{it.prompt},ChoicePractice.retry(quiz,answers).map{it.prompt})
        val perfect=quiz.indices.associateWith { quiz[it].modelAnswer }
        assertEquals(100,ChoicePractice.score(quiz,perfect).percent)
        assertTrue(ChoicePractice.retry(quiz,perfect).isEmpty())
        assertEquals(0,ChoicePractice.score(quiz,emptyMap()).percent)
    }


    @Test fun fullBookAndPrioritySelection() = kotlinx.coroutines.runBlocking {
        val file = java.io.File.createTempFile("cbt", ".txt")
        try {
            file.writeText((1..132).joinToString("\n") { i ->
                val term = "Concept" + ('a' + i/26) + ('a' + i%26)
                "----- Page $i -----\n$term means the property of a material under condition $i."
            } + "\nTerm results and subject marks are detailed on the following pages.")
            val bank = ChoicePractice.bank(file, "", "All topics")
            assertEquals(132, bank.size)
            assertEquals(132, bank.map { it.page }.distinct().size)
            assertEquals(132, ChoicePractice.select(bank,"All questions",0).size)
            assertEquals(101, ChoicePractice.select(bank,"Custom count",101).size)
            val shortlist = ChoicePractice.select(bank,"Prioritized",0)
            assertTrue(shortlist.size in 16..131)
            assertTrue(shortlist.any { it.page!! > 120 })
            assertTrue(bank.none { it.reference.contains("following pages") })
            assertEquals(132,ChoicePractice.bank(file,"","All topics","Explain").size)
        } finally { file.delete() }
        Unit
    }

    @Test fun expiredTestRejectsLateChanges() {
        var time = 0L
        val attempt = PracticeProgress(60L) { time }
        time = 59999
        attempt.choose(0, "A")
        time = 60000
        attempt.choose(0, "B")
        assertTrue(attempt.completed.value)
        assertEquals("A", attempt.answers.value[0])
        assertEquals(60L,attempt.elapsedAtFinish.value)
        val inactive = PracticeProgress(60L) { time }
        inactive.started.value = false
        time += 90000
        inactive.submitIfDue()
        assertTrue(inactive.completed.value && inactive.started.value)
        assertEquals(60L, inactive.elapsedAtFinish.value)
        val untimed = PracticeProgress(0L) { time }
        time += 3600000
        untimed.choose(0,"A")
        assertFalse(untimed.completed.value)
    }
}
