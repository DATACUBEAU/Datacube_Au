package au.datacube.app.data.rag

import org.junit.Assert.*
import org.junit.Test

class AuFollowUpTest {
    @Test fun revisionRetainsPriorTopicAndHonorsLatestVisualRequest() {
        val history=listOf(RagTurn("Explain the water cycle without diagrams", "Water evaporates and condenses."))
        val follow=AuFollowUp.resolve("Show me a diagram",history,false)
        assertTrue(follow.contextual)
        assertTrue(follow.query.contains("water cycle"))
        assertTrue(follow.query.contains("Show me a diagram"))
        assertEquals(AuTeachingPolicy.Visual.REQUESTED,AuTeachingPolicy.plan(follow.query).visual)
        assertEquals(AuScienceTemplate.WATER_CYCLE,AuScienceTemplate.select(follow.query))
        val simple=AuFollowUp.resolve("Explain it simply",history,false)
        assertEquals(AuTeachingPolicy.Level.SIMPLE,AuTeachingPolicy.plan(simple.query).level)
        assertEquals("What is gravity?",AuFollowUp.resolve("What is gravity?",history,false).query)
    }

    @Test fun humanFigureRevisionKeepsSubjectAndDoesNotNestContextForever() {
        val first=AuFollowUp.resolve("Use a stick figure",listOf(RagTurn("Explain classroom participation","Raise your hand to request a turn.")),false)
        assertEquals(AuVisualPlan.Kind.PEOPLE,AuVisualPlan.kind(first.query))
        val next=AuFollowUp.resolve("Make it shorter",listOf(RagTurn(first.query,"A demonstration")),false)
        assertTrue(next.query.contains("classroom participation"))
        assertEquals(1,Regex("Current request:").findAll(next.query).count())
        assertEquals(AuTeachingPolicy.Level.BRIEF,AuTeachingPolicy.plan(next.query).level)
        assertNotNull(AuFollowUp.resolve("Show me a diagram",emptyList(),false).reply)
    }

    @Test fun ambiguousContinuationRetainsActualOptions() {
        val turns = listOf(RagTurn("What is this document about?", "Biology overview."),
            RagTurn("Is that it?", "Which would help?\nA. Cells\nB. Genetics"))
        val result = AuFollowUp.resolve("Okay, go on",turns,true)
        assertTrue(result.reply.orEmpty().contains("A. Cells"))
        assertTrue(result.reply.orEmpty().contains("B. Genetics"))
        assertEquals("Explain Cells",AuFollowUp.resolve("go on with section A",turns,true).query)
    }

    @Test fun standaloneAndNewTopicsAreNotInvented() {
        assertNotNull(AuFollowUp.resolve("go on",emptyList(),true).reply)
        val history = listOf(RagTurn("What is ATP?","ATP transfers energy."))
        assertEquals("What is mitosis?",AuFollowUp.resolve("What is mitosis?",history,true).query)
        assertTrue(AuFollowUp.resolve("tell me more",history,true).query.contains("ATP"))
    }

    @Test fun delegationSelectsOneOfferedTopicWithoutClarification() {
        val history = listOf(RagTurn("Biology overview","Which would help?\nA. Cells\nB. Genetics"))
        val result = AuFollowUp.resolve("Okay, you choose",history,true)
        assertNull(result.reply)
        assertTrue(result.query.startsWith("Explain Cells"))
        assertTrue(result.contextual)
    }

    @Test fun beginnerDocumentQuestionRetainsOverviewIntent() {
        val plan = DocumentQueryInterpreter.understand("Explain this document like I'm a beginner","Biology covers cells and genetics.")
        assertTrue(plan.overview)
    }

    @Test fun pickerOnlyFollowUpInheritsTopicButNeverStalePicker() {
        val turns = listOf(RagTurn("Explain simple pendulum motion @call:motion", "A pendulum oscillates."))
        val next = AuFollowUp.resolve("@call:flow", turns, true)
        assertTrue(next.contextual)
        assertNull(next.reply)
        assertTrue(next.query.contains("pendulum"))
        assertFalse(next.query.contains("@call:motion"))
        assertEquals(AuVisualPlan.Kind.FLOW, AuVisualPlan.select(next.query).kind)
        assertNotNull(AuFollowUp.resolve("@call:flow", emptyList(), true).reply)
        assertEquals("Explain cells @call:tree", AuFollowUp.resolve("Explain cells @call:tree", turns, true).query)
    }

    @Test fun continueWithPickerRemainsContextual() {
        val turns = listOf(RagTurn("Explain photosynthesis @call:flow", "Plants use light."))
        val next = AuFollowUp.resolve("Continue @call:tree", turns, true)
        assertTrue(next.contextual)
        assertTrue(next.query.contains("photosynthesis"))
        assertEquals("tree", AuVisualProtocol.selectedCall(next.query))
        assertFalse(next.query.contains("@call:flow"))
    }


    @Test fun shorthandRequestsKeepThePriorTopic() {
        val turns = listOf(RagTurn("Explain the water cycle", "Water evaporates."))
        val diagram = AuFollowUp.resolve("diagram", turns, true)
        assertTrue(diagram.contextual)
        assertTrue(diagram.query.contains("water cycle"))
        assertEquals(AuTeachingPolicy.Visual.REQUESTED, AuTeachingPolicy.plan(diagram.query).visual)
        val simpler = AuFollowUp.resolve("simpler", turns, true)
        assertEquals(AuTeachingPolicy.Level.SIMPLE, AuTeachingPolicy.plan(simpler.query).level)
        assertNotNull(AuFollowUp.resolve("diagram", emptyList(), true).reply)
        assertEquals("Explain gravity", AuFollowUp.resolve("Explain gravity", turns, true).query)
    }

    @Test fun highlightRangesOnlyRecognizeSupportedTokens() {
        val text = "Explain @call:flow and @call:unknown"
        assertEquals(listOf("@call:flow"), AuVisualProtocol.callRanges(text).map { text.substring(it) })
    }
}
