package au.datacube.app.ui.common

import au.datacube.app.data.rag.AuVisualPlan
import org.junit.Assert.*
import org.junit.Test

class AuVisualControllerTest {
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
    @Test fun videoStoryboardIsValidatedByTheExistingStepDeckRenderer() {
        val raw = "I can create the storyboard here, but this app cannot export a playable video file.\n" +
            "[STEPS] Video storyboard — Photosynthesis\n" +
            "[STEP] Scene 1 — The leaf\nDuration: 4 seconds. Shot: close-up. Action: sunlight reaches the leaf. Narration: Plants capture light.\n" +
            "[STEP] Scene 2 — Energy conversion\nDuration: 5 seconds. Shot: simple cutaway. Action: show the process. Narration: Light energy is stored as chemical energy.\n" +
            "[/STEPS]"
        val result = AuVisualController.complete("Create a video about photosynthesis", raw)
        assertEquals("Validated native visual", result.event)
        assertTrue(AuResponseParser.parse(result.answer).any { it is AuResponseBlock.Steps })
    }
}

