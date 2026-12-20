package au.datacube.app.data.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SequentialDocumentDigestTest {
    @Test fun denseBatchSplitKeepsBothHalves() {
        val input = "a".repeat(4500) + "😀" + "b".repeat(4500)
        val (a, b) = SequentialDocumentDigest.splitInput(input)
        assertEquals(input, a + b)
        assertTrue(!a.last().isHighSurrogate() && !b.first().isLowSurrogate())
    }

    @Test fun everyCharacterSurvivesBoundedSequentialReading() {
        val input = (1..9000).joinToString("\n") { "Section $it: key facts and a relationship." }
        val chunks = input.reader().buffered().use { reader ->
            generateSequence { SequentialDocumentDigest.nextChunk(reader) }.toList()
        }
        assertTrue(chunks.size > 10)
        assertTrue(chunks.all { it.length <= SequentialDocumentDigest.BLOCK_CHARS })
        assertEquals(input, chunks.joinToString(""))
    }

    @Test fun neverSplitsSurrogatePairsAtChunkBoundary() {
        val input = "x".repeat(SequentialDocumentDigest.BLOCK_CHARS - 1) + "😀" + "y".repeat(8000)
        val chunks = input.reader().buffered().use { reader ->
            generateSequence { SequentialDocumentDigest.nextChunk(reader) }.toList()
        }
        assertEquals(input, chunks.joinToString(""))
        assertTrue(chunks.none { it.last().isHighSurrogate() || it.first().isLowSurrogate() })
    }
}
