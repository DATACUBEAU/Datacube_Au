package au.datacube.app.data.rag

import org.junit.Assert.*
import org.junit.Test

class AuContextBudgetTest {
    @Test fun clippingRespectsEstimatedTokensCharactersAndUnicodeBoundaries() {
        val examples = listOf("alpha beta gamma", "abcédef 你好 world", "hello 😀 world", "x".repeat(2000), "   words and spaces   ", "table | value = 200")
        for (source in examples) for (tokens in 0..20) for (chars in listOf(0, 1, 4, 12, source.length)) {
            val clipped = AuContextBudget.clip(source, tokens, chars)
            assertTrue(source.startsWith(clipped))
            assertTrue(clipped.length <= chars)
            assertTrue(AuContextBudget.estimate(clipped) <= tokens)
            assertFalse(clipped.lastOrNull()?.isHighSurrogate() == true)
        }
    }

    @Test fun completeExcerptRemainsUnchangedAndMixedWordsAreBounded() {
        assertEquals("hello world", AuContextBudget.clip("hello world", 20, 20))
        assertEquals("abc", AuContextBudget.clip("abcédef", 1, 20))
        assertEquals("", AuContextBudget.clip("😀", 1, 20))
    }
}
