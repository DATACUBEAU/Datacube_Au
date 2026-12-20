package au.datacube.app.data.rag

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AuIntelligenceEngineTest {
    @Test fun simpleRequestsDoNotTriggerMultipleSearches() {
        val plan = AuIntelligenceRouter.plan("Define gravity", "gravity", true)
        assertEquals(AuIntelligenceRouter.Route.SINGLE_SHOT, plan.route)
        assertEquals(listOf("gravity"), plan.queries)
        assertEquals(AuIntelligenceRouter.Route.DIRECT,
            AuIntelligenceRouter.plan("Hello", "Hello", false).route)
    }
    @Test fun comparisonsUseBoundedSearchAndPreserveOriginal() = runBlocking {
        val q = "Compare mitosis and meiosis"
        val plan = AuIntelligenceRouter.plan(q,q,true,effort = AuEffort.DEEP)
        assertEquals(AuIntelligenceRouter.Route.MULTI_HOP, plan.route)
        assertEquals(listOf(q,"mitosis","meiosis"), plan.queries)
        val calls = mutableListOf<String>()
        val results = AuIntelligenceRouter.retrieve(plan, 3,
            search = { calls.add(it); listOf(it, "shared") }, key = { it })
        assertEquals(3, calls.size)
        assertEquals(listOf(q,"mitosis","meiosis"),results)
        assertEquals(1, AuIntelligenceRouter.plan(q,q,true,effort = AuEffort.FAST).queries.size)
    }
    @Test fun balancedComparisonSkipsExtraSearchWhenInitialEvidenceContainsBothTopics() = runBlocking {
        val q = "Compare mitosis and meiosis"
        val plan = AuIntelligenceRouter.plan(q,q,true,effort = AuEffort.BALANCED)
        val calls = mutableListOf<String>()
        val result = AuIntelligenceRouter.retrieve(plan,3,
            search = { calls.add(it); listOf("Mitosis and meiosis are forms of cell division.") },
            key = { it }, coverageText = { it })
        assertEquals(1,calls.size)
        assertEquals(1,result.size)
    }
    @Test fun failedSearchUsesOneFocusedRecovery() = runBlocking {
        val q = "Please explain the photovoltaic inverter"
        val plan = AuIntelligenceRouter.plan(q,q,true)
        val calls = mutableListOf<String>()
        val results = AuIntelligenceRouter.retrieve(plan, 4,
            search = { query -> calls.add(query); if (calls.size == 1) emptyList() else listOf("source") },
            key = { it })
        assertEquals(2,calls.size)
        assertEquals(listOf("source"),results)
    }
    @Test fun exactLookupAndConceptualSearchUseDifferentFusionWeights() {
        val lexical = RagEvidence("Exact table cell", 2)
        val semantic = RagEvidence("Related explanation", 8)
        assertEquals(lexical, GroundedRagPlanner.fuse(listOf(lexical),listOf(semantic),1,"table row 3").first())
        assertEquals(semantic, GroundedRagPlanner.fuse(listOf(lexical),listOf(semantic),1,"Explain the relationship").first())
    }
    @Test fun structureKeepsChapterAndNestedSection() {
        val path = AuTextbookBoundaries.SectionPath()
        path.accept("Chapter 1: Basics")
        path.accept("1.2 Energy")
        assertEquals("Chapter 1: Basics > 1.2 Energy", path.value())
        path.accept("Chapter 2: Electricity")
        assertEquals("Chapter 2: Electricity",path.value())
        val text = "A".repeat(440) + ". " + "B".repeat(500)
        assertEquals(441,AuTextbookBoundaries.end(text,800))
    }
    @Test fun evidenceReductionKeepsRelevantSourceAndTokenBound() {
        val text = "Unrelated introduction. ".repeat(60) + "Photovoltaic inverters convert direct current into alternating current."
        val reduced = AuContextBudget.reduce("photovoltaic inverters",text,120,350)
        assertTrue(reduced.contains("Photovoltaic inverters"))
        assertTrue(AuContextBudget.estimate(reduced) <= 120)
        assertTrue(reduced.length <= 350)
    }
    @Test fun reviewOnlyTriggersForComplexUncitedAnswers() {
        val draft = "This explanation compares the two mechanisms in detail and describes the major differences in their operation. ".repeat(2)
        assertTrue(AuConditionalReview.needsReview("Compare mitosis and meiosis",draft,2,AuEffort.DEEP))
        assertFalse(AuConditionalReview.needsReview("Compare mitosis and meiosis",draft+" [1]",2,AuEffort.DEEP))
        assertFalse(AuConditionalReview.needsReview("Compare mitosis and meiosis",draft,2,AuEffort.FAST))
        assertFalse(AuConditionalReview.needsReview("Define mitosis",draft,2,AuEffort.DEEP))
    }

    @Test fun formatOnlyFollowUpDoesNotRepeatPriorComparisonSearchPlan() {
        val follow = AuFollowUp.resolve("Show me @call:tree",
            listOf(RagTurn("Compare mitosis and meiosis @call:flow", "Two types of division.")), true)
        val plan = AuIntelligenceRouter.plan(follow.query, follow.query, true, effort = AuEffort.DEEP)
        assertEquals(AuIntelligenceRouter.Route.SINGLE_SHOT, plan.route)
        assertEquals(1, plan.queries.size)
        assertTrue(plan.queries.single().contains("mitosis and meiosis"))
        assertFalse(plan.queries.single().contains("@call:"))
        assertFalse(plan.queries.single().contains("Current request:"))
    }

}
