package au.datacube.app.data.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuVisualPlanInstructionTest {
    @Test fun naturalVisualPresentationRequestSelectsNativeMap() {
        val question = "Give me a visual presentation of this document"
        assertEquals(AuTeachingPolicy.Visual.REQUESTED, AuTeachingPolicy.plan(question).visual)
        val selection = AuVisualPlan.select(question)
        assertEquals(AuVisualPlan.Kind.MAP, selection.kind)
        val instruction = AuVisualPlan.instruction(question, selection)
        assertTrue(instruction.contains("[MAP] Short title"))
        assertTrue(instruction.contains("renderer expects [MAP] Title"))
        assertTrue(instruction.contains("The title MUST share the opening [MAP] line"))
        assertTrue(instruction.contains("Never output a header row"))
        assertTrue(instruction.contains("NODE | n1 | Main idea"))
    }
    @Test fun genericDrawRequestSelectsAnAvailableNativeVisualInsteadOfImageGeneration() {
        val question = "Draw a visual diagram of photosynthesis"
        assertEquals(AuTeachingPolicy.Visual.REQUESTED, AuTeachingPolicy.plan(question).visual)
        val selection = AuVisualPlan.select(question)
        assertEquals(AuVisualPlan.Kind.MAP, selection.kind)
        val instruction = AuVisualPlan.instruction(question, selection)
        assertTrue(instruction.contains("built-in native visual renderer"))
        assertTrue(instruction.contains("[MAP]"))
        assertTrue(instruction.contains("Do not need an image-generation model") || instruction.contains("You do not need an image-generation model"))
    }

    @Test fun summariesCanSelectOneEvidenceGroundedNativeVisualWhenUseful() {
        val instruction = AuVisualPlan.optionalInstruction("Summarize this document")
        assertTrue(instruction != null)
        assertTrue(instruction!!.contains("inspect the supplied source content"))
        assertTrue(instruction.contains("[FLOW]"))
        assertTrue(instruction.contains("[TREE]"))
        assertTrue(instruction.contains("[MAP]"))
        assertTrue(instruction.contains("If no visual adds value"))
    }
}

