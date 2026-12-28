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
                assertTrue(q.reference.contains(q.modelAnswer))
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
        val gap=ChoicePractice.build(listOf(SourceSnippet("Plants convert sunlight into energy through photosynthesis.",8))+evidence,5,"Plants").single()
        assertTrue(gap.prompt.contains("____"))
        assertTrue(gap.reference.contains(gap.modelAnswer))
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
}
