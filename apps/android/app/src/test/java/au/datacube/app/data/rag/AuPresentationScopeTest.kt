package au.datacube.app.data.rag

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AuPresentationScopeTest {
    private fun row(ordinal: Int, path: String) =
        PassageIndexRow(100L + ordinal, IndexedPassage("Evidence $ordinal", null, ordinal, 0, path))

    private suspend fun collect(scope: String, rows: List<PassageIndexRow>, output: MutableList<Int>,
        expectedCount: Int = rows.size, batchSize: Int = 64): Int =
        AuPresentationScope.visit(requireNotNull(AuPresentationScope.heading(scope)), expectedCount,
            batchAfter = { after -> rows.filter { it.rowId > after }.take(batchSize) },
            onPassage = { output += it.ordinal })

    @Test fun headingIdentityMatchesNestedPathsButNotAdjacentIdentifiers() {
        val chapter = requireNotNull(AuPresentationScope.heading("chapter 1 of this document"))
        assertNotNull(chapter.matchingPrefix("# Chapter 1: Cell biology > ## 1.2 Structures"))
        assertNull(chapter.matchingPrefix("Chapter 10: Other"))
        assertNull(chapter.matchingPrefix("Chapter 1.1: Other"))
        assertNull(chapter.matchingPrefix("Chapter 2: Other"))
        assertNull(AuPresentationScope.heading("photosynthesis"))
        val section = requireNotNull(AuPresentationScope.heading("section 2.1"))
        assertNotNull(section.matchingPrefix("Chapter 2 > 2.1 Photosynthesis > ### Reactions"))
        assertNull(section.matchingPrefix("Chapter 2 > 2.10 Different topic"))
    }

    @Test fun streamsEveryMatchedPassageAcrossBatchesInOrder() = runBlocking {
        val rows = (0..180).map { ordinal ->
            row(ordinal, when (ordinal) {
                in 11..70 -> "Chapter 4: Cells > Section 4.1"
                in 71..153 -> "Chapter 4: Cells > Section 4.2"
                else -> "Chapter 5: Other"
            })
        }
        val output = mutableListOf<Int>()
        assertEquals(143, collect("chapter 4", rows, output))
        assertEquals((11..153).toList(), output)
    }

    @Test fun rejectsAmbiguousDisjointHeadingsAndUnmatchedCompositeRequests() = runBlocking {
        val rows = listOf(row(0, "Chapter 1: Cells"), row(1, "Chapter 2: Energy"),
            row(2, "Chapter 1: Ecology"))
        assertTrue(runCatching { collect("chapter 1", rows, mutableListOf()) }.exceptionOrNull()
            is AuPresentationScope.Unavailable)
        val exact = mutableListOf<Int>()
        assertEquals(1, collect("chapter 1: Ecology", rows, exact))
        assertEquals(listOf(2), exact)
        assertTrue(runCatching { collect("chapter 1 and 2", rows, mutableListOf()) }.exceptionOrNull()
            is AuPresentationScope.Unavailable)
    }

    @Test fun rejectsIncompleteIndexAndPropagatesCancellation() = runBlocking {
        val rows = (0..2).map { row(it, "Chapter 1: Cells") }
        assertTrue(runCatching { collect("chapter 1", rows, mutableListOf(), expectedCount = 4) }.isFailure)
        val output = mutableListOf<Int>()
        val error = runCatching {
            AuPresentationScope.visit(requireNotNull(AuPresentationScope.heading("chapter 1")), rows.size,
                { after -> rows.filter { it.rowId > after } }) {
                output += it.ordinal
                if (it.ordinal == 1) throw CancellationException("stop")
            }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(listOf(0, 1), output)
    }
}
