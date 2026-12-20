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
        val plan = AuPresentationPlanner.plan(digest, sourceComplete = true)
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

    @Test fun splitsLongDigestWithoutLosingTailOrHeading() {
        val digest = "# Chapter\n" + "evidence ".repeat(225) + "LAST_FACT"
        val plan = AuPresentationPlanner.plan(digest, sourceComplete = true)
        assertTrue(plan.sections.size >= 2)
        assertTrue(plan.sections.first().sourceEvidence.startsWith("# Chapter"))
        assertTrue(plan.sections.last().sourceEvidence.endsWith("LAST_FACT"))
        assertEquals(digest, plan.sections.joinToString("") { it.sourceEvidence })
        assertTrue(plan.digestEvidenceComplete)
        assertTrue(plan.sourceComplete)
    }

    @Test fun groupsSmallBlocksAndKeepsAllEvidenceWhenItFits() {
        val digest = (1..20).joinToString("\n\n") { "Section $it evidence." }
        val plan = AuPresentationPlanner.plan(digest, maxSections = 3, sourceComplete = true)
        assertTrue(plan.sections.size <= 3)
        assertEquals(digest, plan.sections.joinToString("\n\n") { it.sourceEvidence })
        assertEquals(plan.totalEvidenceChunks, plan.retainedEvidenceChunks)
        assertTrue(plan.digestEvidenceComplete)
    }

    @Test fun excessiveDigestRetainsTailButNeverClaimsCompleteEvidence() {
        val digest = (1..12).joinToString("\n\n") { "Block $it: " + "e".repeat(1100) + " END_$it" }
        val plan = AuPresentationPlanner.plan(digest, maxSections = 4, sourceComplete = true)
        assertEquals(4, plan.sections.size)
        assertEquals((1..4).toList(), plan.sections.map { it.index })
        assertTrue(plan.sections.first().sourceEvidence.startsWith("Block 1:"))
        assertTrue(plan.sections.last().sourceEvidence.endsWith("END_12"))
        assertTrue(plan.digestProcessingComplete)
        assertFalse(plan.digestEvidenceComplete)
        assertFalse(plan.sourceComplete)
        assertEquals(12, plan.totalEvidenceChunks)
        assertEquals(4, plan.retainedEvidenceChunks)
        assertTrue(plan.sections.all { it.sourceEvidence.length <= AuPresentationPlanner.MAX_EVIDENCE_CHARS })
    }

    @Test fun unspecifiedCoverageIsNotAssumedAndAllExplicitContractsAreRetained() {
        val visuals = listOf("workflow", "bar", "pie", "steps", "plot", "scatter", "motion")
        for (visual in visuals) {
            val plan = AuPresentationPlanner.plan("Readable excerpt", requestedVisual = visual)
            assertEquals(visual, plan.sections.single().visual)
            assertFalse(plan.digestProcessingComplete)
            assertFalse(plan.sourceComplete)
        }
    }

    @Test fun refusesBlankDigestAndRecordsBoundedCoverage() {
        assertTrue(runCatching { AuPresentationPlanner.plan("  ") }.isFailure)
        val plan = AuPresentationPlanner.plan("A readable source summary.", sourceComplete = false)
        assertFalse(plan.sourceComplete)
        assertTrue(plan.sections.single().sourceEvidence.isNotBlank())
    }
}
