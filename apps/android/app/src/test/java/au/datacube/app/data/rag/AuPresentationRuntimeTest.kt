package au.datacube.app.data.rag

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AuPresentationRuntimeTest {
    @Test fun literalFlowUsesTheExistingNativeContract() {
        val section = AuPresentationPlanner.plan("First collect data. Then review results.", "flow").sections.single()
        val result = AuPresentationRuntime.validate(section, """
            We review the collected data.
            [FLOW] Review procedure
            collect data
            review results
            [/FLOW]
        """.trimIndent())
        assertNotNull(result.visualPayload)
        assertEquals("We review the collected data.", result.explanation)
    }

    @Test fun invalidAndUnsupportedVisualsKeepUsefulText() {
        val flow = AuPresentationPlanner.plan("First collect data. Then review results.", "flow").sections.single()
        val malformed = AuPresentationRuntime.validate(flow, "Read the section.\n[FLOW] Process\ncollect data")
        assertNull(malformed.visualPayload)
        assertEquals("Read the section.", malformed.explanation)
        val invented = AuPresentationRuntime.validate(flow,
            "Read the section.\n[FLOW] Process\ncollect data\nwrite a report\n[/FLOW]")
        assertNull(invented.visualPayload)
        val reversed = AuPresentationRuntime.validate(flow,
            "Read the section.\n[FLOW] Process\nreview results\ncollect data\n[/FLOW]")
        assertNull(reversed.visualPayload)
        val chart = AuPresentationPlanner.plan("The source contains no measurements.", "bar").sections.single()
        val unsupported = AuPresentationRuntime.validate(chart,
            "No measurements were reported.\n[BAR] Counts\nA | 5\nB | 7\n[/BAR]")
        assertNull(unsupported.visualPayload)
        assertEquals("No measurements were reported.", unsupported.explanation)
    }

    @Test fun mapRequiresTheActualDirectedRelationshipPhrase() {
        val section = AuPresentationPlanner.plan("Roots absorb water.", "map").sections.single()
        val result = AuPresentationRuntime.validate(section, """
            Roots absorb water.
            [MAP] Relationship
            NODE | n1 | Roots
            NODE | n2 | water
            EDGE | n1 | n2 | absorb
            [/MAP]
        """.trimIndent())
        assertNotNull(result.visualPayload)
        val wrong = AuPresentationRuntime.validate(section,
            "Roots absorb water.\n[MAP] Relationship\nNODE | n1 | Roots\nNODE | n2 | water\nEDGE | n2 | n1 | absorb\n[/MAP]")
        assertNull(wrong.visualPayload)
    }

    @Test fun sequentialGenerationResumesWithoutDuplicatingSavedWork() = runBlocking {
        val plan = AuPresentationPlanner.plan("First topic.\n\nSecond topic.\n\nThird topic.")
        val started = mutableListOf<Int>()
        val progress = mutableListOf<Int>()
        var saved = emptyList<AuPresentationRuntime.SectionResult>()
        val interrupted = runCatching {
            AuPresentationRuntime.generate(plan,
                generateSection = { section, input ->
                    assertTrue(input.contains(section.sourceEvidence))
                    started += section.index
                    if (section.index == 2) throw CancellationException("stopped")
                    "Explanation for section ${section.index}."
                },
                saveCompleted = { saved = it },
                onProgress = { count, _ -> progress += count })
        }
        assertTrue(interrupted.exceptionOrNull() is CancellationException)
        assertEquals(listOf(1, 2), started)
        assertEquals(listOf(0, 1), progress)
        assertEquals(listOf(1), saved.map { it.section.index })
        started.clear()
        val resumed = AuPresentationRuntime.generate(plan, completed = saved,
            generateSection = { section, _ ->
                started += section.index
                "Explanation for section ${section.index}."
            }, saveCompleted = { saved = it })
        assertEquals(listOf(2, 3), started)
        assertEquals(listOf(1, 2, 3), resumed.map { it.section.index })
    }

    @Test fun cancellationBetweenCommittedSectionsLeavesTheSavedPrefix() = runBlocking {
        val plan = AuPresentationPlanner.plan("First topic.\n\nSecond topic.")
        var saved = emptyList<AuPresentationRuntime.SectionResult>()
        val stopped = runCatching {
            AuPresentationRuntime.generate(plan,
                generateSection = { _, _ -> "Explanation." },
                saveCompleted = { saved = it },
                onProgress = { count, _ -> if (count == 1) throw CancellationException("stop") })
        }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
        assertEquals(1, saved.size)
    }

    @Test fun mismatchedCheckpointIsRejectedBeforeInference() = runBlocking {
        val plan = AuPresentationPlanner.plan("Original evidence.")
        val wrong = AuPresentationRuntime.validate(
            AuPresentationPlanner.plan("Different evidence.").sections.single(), "Explanation.")
        assertTrue(runCatching {
            AuPresentationRuntime.generate(plan, listOf(wrong),
                generateSection = { _, _ -> error("Must not generate") },
                saveCompleted = { error("Must not write") })
        }.isFailure)
    }
}
