package au.datacube.app.ui.common

import au.datacube.app.data.rag.AuVisualPlan
import org.junit.Assert.*
import au.datacube.app.data.rag.AuFollowUp
import au.datacube.app.data.rag.RagTurn
import org.junit.Test

class AuVisualControllerTest {
    @Test fun indentedTreePreservesParentage() {
        val raw = "- Matter\n  - Pure substances\n    - Elements\n    - Compounds\n  - Mixtures"
        val response = AuVisualController.complete("@call:tree Classify matter", raw).answer
        assertTrue(response.contains("4 | 3 | Elements"))
        assertTrue(response.contains("6 | 2 | Mixtures"))
    }

    @Test fun outlineWithParagraphsBecomesANativeVisual() {
        val raw = "**1. Registration**\nEnter details.\n\n**2. Login**\nSign in.\n**3. Course Selection**\nChoose.\n**4. Examination Completion**\nSubmit."
        val answer = AuVisualController.complete("@call:flow Show student registration", raw).answer
        assertTrue(AuResponseParser.parse(answer).first() is AuResponseBlock.Flow)
        assertTrue(answer.endsWith(raw))
        val topics = AuVisualController.complete("@call:tree Classify matter", "**Pure substances**\nExample.\n**Mixtures**\nExample.")
        assertTrue(AuResponseParser.parse(topics.answer).first() is AuResponseBlock.Tree)
    }

    @Test fun pieNeedsRealValuesAndAcceptsThemOnTheNextTurn() {
        val request = requireNotNull(AuChatVisuals.direct("@call:pie", RagTurn("Poster", "Starts at 7 PM")))
        assertTrue(request.contains("whole"))
        val reply = requireNotNull(AuChatVisuals.direct("Food 60%, Travel 40%", RagTurn("@call:pie", request)))
        assertTrue(AuResponseParser.parse(reply).single() is AuResponseBlock.PieChart)
        assertTrue(reply.contains("Food | 60"))
        assertFalse(AuChatVisuals.direct("Food 60%, Travel 20% @call:pie", null).orEmpty().contains("[PIE]"))
        assertNull(AuChatVisuals.direct("Explain food without charts @call:pie", null))
    }

    @Test fun summaryHeadingsCanRenderImmediatelyAsAVisualFollowUp() {
        val turn = RagTurn("Summarise chapter 3", "**Neural networks:**\nFirst.\n**Memory:**\nSecond.")
        val query = "Show a visual explanation"
        assertTrue(AuFollowUp.resolve(query, listOf(turn), true).query.contains("chapter 3"))
        val map = requireNotNull(AuChatVisuals.direct(query, turn))
        assertTrue(AuResponseParser.parse(map).single() is AuResponseBlock.RelationshipMap)
        assertTrue(map.contains("Neural networks"))
    }

    @Test fun acceptedOfferRetainsSpecificTopic() {
        val turn = RagTurn("Define matter", "Matter occupies space. Would you like to explore states of matter?")
        val result = AuFollowUp.resolve("Yes", listOf(turn), true)
        assertTrue(result.contextual)
        assertTrue(result.query.contains("states of matter"))
    }

    @Test fun safeStreamRecoveryRequiresValidCompleteRows() {
        val answer = AuVisualController.finishStream("[MAP]\nEnergy\nNODE | a | Heat\nNODE | b | Ice\nEDGE | a | b | melts", 0)
        assertTrue(AuResponseParser.parse(answer).single() is AuResponseBlock.RelationshipMap)
        assertEquals("Useful text.", AuVisualController.finishStream("Useful text.\n[PIE] Partial\nA | 1\nB | 2", 0))
    }

    @Test fun answerDisplayKeepsActualNumbersAndCode() {
        assertEquals("Layer 2. Use array[1] and `[2]`.", chatProse("Layer 2 [1]. Use array[1] and `[2]`.", 2))
    }

    @Test fun genericVisualUsesOneSpecificContract() {
        val question = "Create a visual diagram of how this process works"
        val selection = AuVisualPlan.select(question)
        assertEquals(AuVisualPlan.Kind.FLOW, selection.kind)
        val instruction = AuVisualPlan.instruction(question, selection)
        assertTrue(instruction.contains("[FLOW]"))
        assertFalse(instruction.contains("[SKETCH]"))
    }
    @Test fun requestedFlowRecoversExistingOrderedStepsWithoutInventingContent() {
        val raw = "Here is the process.\n1. Dart sends a method request [1].\n2. Android executes the method [2].\n3. Return the result [1].\nThe channel carries the result."
        val result = AuVisualController.complete("Create a flowchart of MethodChannel", raw)
        val flow = AuResponseParser.parse(result.answer).filterIsInstance<AuResponseBlock.Flow>().single()
        assertEquals(listOf("Dart sends a method request [1].", "Android executes the method [2].", "Return the result [1]."),flow.steps)
        assertTrue(result.answer.contains("The channel carries the result."))
        assertNotNull(result.event)
    }
    @Test fun missingNumericDataDoesNotInventChart() {
        val raw = "There is not enough data to make a graph."
        val result = AuVisualController.complete("Create a bar chart of revenue",raw)
        assertEquals(raw,result.answer)
        assertFalse(AuResponseParser.parse(result.answer).any { it is AuResponseBlock.BarChart })
    }
    @Test fun textOnlyAndOrdinaryRepliesAreUnchanged() {
        val raw = "1. One\n2. Two"
        assertEquals(raw,AuVisualController.complete("Explain without diagrams",raw).answer)
        assertEquals(raw,AuVisualController.complete("List two things",raw).answer)
    }
    @Test fun lineAndScatterAreNotInterchangeable() {
        val body = " Position\nAXES | Time | Position\n0 | 1\n1 | 2\n"
        val line = "[PLOT]" + body + "[/PLOT]"
        val scatter = "[SCATTER]" + body + "[/SCATTER]"
        assertEquals("Validated native visual", AuVisualController.complete("Create a line chart",line).event)
        assertEquals("Validated native visual", AuVisualController.complete("Create a scatter plot",scatter).event)
        assertTrue(AuVisualController.complete("Create a line chart",scatter).answer.contains("requested visual could not be rendered"))
        assertTrue(AuVisualController.complete("Create a scatter plot",line).answer.contains("requested visual could not be rendered"))
    }

    @Test fun mapWithTitleOnOpeningTagLineIsAccepted() {
        val raw = "[MAP] Main ideas\nNODE | n1 | Main idea\nNODE | n2 | Supporting idea\nEDGE | n1 | n2 | explains\n[/MAP]"
        val result = AuVisualController.complete("Give me a visual presentation of this document", raw)
        assertEquals("Validated native visual", result.event)
        assertTrue(AuResponseParser.parse(result.answer).any { it is AuResponseBlock.RelationshipMap })
    }

    @Test fun mapWithTitleOnSeparateLineIsNotReportedAsRendered() {
        val raw = "[MAP]\nMain ideas\nNODE | n1 | Main idea\nNODE | n2 | Supporting idea\nEDGE | n1 | n2 | explains\n[/MAP]"
        val result = AuVisualController.complete("Give me a visual presentation of this document", raw)
        assertTrue(result.answer.contains("requested visual could not be rendered"))
        assertFalse(AuResponseParser.parse(result.answer).any { it is AuResponseBlock.RelationshipMap })
    }

    @Test fun disconnectedMapIsNotReportedAsValidated() {
        val raw = "[MAP] Relationships\nNODE | a | A\nNODE | b | B\nNODE | c | C\nNODE | d | D\nEDGE | a | b | first\nEDGE | c | d | second\n[/MAP]"
        val result = AuVisualController.complete("Create a relationship map", raw)
        assertTrue(result.answer.contains("requested visual could not be rendered"))
        assertFalse(AuResponseParser.parse(result.answer).any { it is AuResponseBlock.RelationshipMap })
    }

    @Test fun validExistingFlowNeedsNoRepair() {
        val raw = "[FLOW] Platform calls\nSend request\nReceive result\n[/FLOW]"
        assertEquals(raw,AuVisualController.complete("Create a flowchart",raw).answer)
    }
}

