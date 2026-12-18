package au.datacube.app.data.rag

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AuPresentationScopeIndexTest {
    @Test fun committedIndexSuppliesMiddleAndTailOfRequestedHeadingOnly() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = "presentation-scope-${UUID.randomUUID()}"
        val source = File.createTempFile("presentation-scope", ".txt", context.cacheDir)
        val index = LocalPassageIndex(context)
        try {
            source.writeText(buildString {
                appendLine("Chapter 1: Before")
                appendLine("Unrelated before evidence.")
                appendLine("Chapter 2: Cells")
                appendLine("Requested first evidence.")
                repeat(70) { appendLine("Cells have membrane structures, and the membrane regulates passage of substances. ".repeat(12)) }
                appendLine("Requested middle evidence.")
                repeat(70) { appendLine("Cell structures perform specific roles, and these roles support the function of tissues. ".repeat(12)) }
                appendLine("Requested tail evidence.")
                appendLine("Chapter 3: After")
                appendLine("Unrelated after evidence.")
            })
            index.build(id, source)
            val snapshot = requireNotNull(index.snapshot(id, source))
            val output = mutableListOf<IndexedPassage>()
            val count = AuPresentationScope.visit(requireNotNull(AuPresentationScope.heading("chapter 2")),
                snapshot.count, { after -> index.batchAfter(id, after) }, { output += it })
            assertEquals(output.size, count)
            assertTrue(count > 64)
            assertTrue(output.all { it.sectionPath.contains("Chapter 2: Cells") })
            assertTrue(output.any { it.text.contains("Requested first evidence.") })
            assertTrue(output.any { it.text.contains("Requested middle evidence.") })
            assertTrue(output.any { it.text.contains("Requested tail evidence.") })
            assertFalse(output.any { it.text.contains("Unrelated before evidence.") || it.text.contains("Unrelated after evidence.") })
            assertEquals(output.map { it.ordinal }.sorted(), output.map { it.ordinal })
        } finally {
            index.remove(id)
            index.close()
            source.delete()
        }
    }
}
