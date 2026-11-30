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
    @Test fun validExistingFlowNeedsNoRepair() {
        val raw = "[FLOW] Platform calls\nSend request\nReceive result\n[/FLOW]"
        assertEquals(raw,AuVisualController.complete("Create a flowchart",raw).answer)
    }
}
