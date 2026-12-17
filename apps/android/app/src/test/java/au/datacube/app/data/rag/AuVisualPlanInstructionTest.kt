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
    @Test fun videoRequestRoutesToStoryboardInsteadOfImageGenerationRefusal() {
        val question = "Can you create a video about photosynthesis?"
        assertEquals(AuTeachingPolicy.Visual.REQUESTED, AuTeachingPolicy.plan(question).visual)
        val selection = AuVisualPlan.select(question)
        assertEquals(AuVisualPlan.Kind.VIDEO_STORYBOARD, selection.kind)
        val instruction = AuVisualPlan.instruction(question, selection)
        assertTrue(instruction.contains("VIDEO STORYBOARD"))
        assertTrue(instruction.contains("cannot export a playable video file"))
        assertTrue(instruction.contains("[STEPS]"))
    }
}

