package au.datacube.app.data.rag

import org.junit.Assert.*
import org.junit.Test

/** Deterministic routing/contract fixtures. These do not measure model answer quality. */
class AuTeachingEvaluationTest {
    @Test fun subjectAndDifficultyRegressionMatrix() {
        data class Case(val question:String,val subject:AuTeachingPolicy.Subject,val level:AuTeachingPolicy.Level)
        val cases=listOf(
            Case("Explain algebra in simple terms",AuTeachingPolicy.Subject.MATHEMATICS,AuTeachingPolicy.Level.SIMPLE),
            Case("Explain physics momentum at university level",AuTeachingPolicy.Subject.PHYSICS,AuTeachingPolicy.Level.ADVANCED),
            Case("Explain photosynthesis briefly",AuTeachingPolicy.Subject.BIOLOGY,AuTeachingPolicy.Level.BRIEF),
            Case("Explain a database algorithm",AuTeachingPolicy.Subject.COMPUTING,AuTeachingPolicy.Level.AUTO),
            Case("Explain historical literature",AuTeachingPolicy.Subject.HUMANITIES,AuTeachingPolicy.Level.AUTO),
            Case("Explain economics in plain English",AuTeachingPolicy.Subject.BUSINESS,AuTeachingPolicy.Level.SIMPLE)
        )
        cases.forEach { case ->
            val p=AuTeachingPolicy.plan(case.question)
            assertEquals(case.question,case.subject,p.subject)
            assertEquals(case.question,case.level,p.level)
        }
    }
    @Test fun latestRevisionWinsWithoutInventingAnotherTopic() {
        val history=listOf(RagTurn("Explain the water cycle","Evaporation and condensation."))
        listOf("Why is that?","How does it work?","Give me another example","Use text only").forEach {
            val result=AuFollowUp.resolve(it,history,false)
            assertTrue(it,result.contextual)
            assertTrue(it,result.query.contains("water cycle"))
            assertTrue(it,result.query.contains(it))
        }
        val textOnly=AuFollowUp.resolve("Use text only",history,false)
        assertEquals(AuTeachingPolicy.Visual.TEXT_ONLY,AuTeachingPolicy.plan(textOnly.query).visual)
        assertNull(AuVisualPlan.select(textOnly.query).template)
        assertEquals("Explain databases",AuFollowUp.resolve("Explain databases",history,false).query)
    }
    @Test fun newVisualContractsAreSpecificAndRespectScope() {
        val requests=mapOf("Draw a human figure" to "[PEOPLE]","Create a knowledge graph" to "[MAP]",
            "Show a scatter plot" to "[SCATTER]","Create a historical timeline" to "[TIMELINE]",
            "Explain the unit circle" to "[SIM] unit-circle")
        requests.forEach { (q,expected) ->
            assertTrue(q,AuVisualPlan.instruction(q).contains(expected))
        }
        assertFalse(AuTeachingPolicy.plan("Explain algebra using text only").instruction().contains("[CALC]"))
        assertTrue(AuTeachingPolicy.plan("Explain algebra").instruction().contains("[CALC]"))
    }
}
