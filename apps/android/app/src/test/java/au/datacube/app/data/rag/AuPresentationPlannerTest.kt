package au.datacube.app.data.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuPresentationPlannerTest {
    @Test fun keepsDocumentTopicsInSourceOrderAndSelectsRelevantVisuals() {
        val digest = """
            # Cell structure
            Cells contain a nucleus and membrane. The organelles perform specialized functions.

            # Photosynthesis process
            Photosynthesis occurs in stages and converts light energy into chemical energy.

            # Historical development
            Scientists developed the modern cell theory over several centuries.
        """.trimIndent()
        val plan = AuPresentationPlanner.plan(digest)
        assertEquals(3, plan.sections.size)
        assertEquals(listOf("Cell structure", "Photosynthesis process", "Historical development"),
            plan.sections.map { it.title })
        assertEquals(listOf("sketch", "flow", "timeline"), plan.sections.map { it.visual })
        assertTrue(plan.sourceComplete)
    }

    @Test fun explicitVisualChoiceOverridesAutomaticSelection() {
        val plan = AuPresentationPlanner.plan("A process has several stages.", requestedVisual = "tree")
        assertEquals("tree", plan.sections.single().visual)
    }

    @Test fun refusesBlankDigestAndRecordsBoundedCoverage() {
        assertTrue(runCatching { AuPresentationPlanner.plan("  ") }.isFailure)
        val plan = AuPresentationPlanner.plan("A readable source summary.", sourceComplete = false)
        assertFalse(plan.sourceComplete)
        assertTrue(plan.sections.single().sourceEvidence.isNotBlank())
    }
}
