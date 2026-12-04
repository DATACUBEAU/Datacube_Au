package au.datacube.app.notifications

import org.junit.Assert.*
import org.junit.Test

class ChatNotificationPreviewTest {
    @Test fun usesVisibleProseNotPrivateReasoningOrVisualCommands() {
        val answer = "<think>Hidden reasoning</think>**Matter** is anything with mass. [1]\n[MAP] Example\nNODE | a | A\nNODE | b | B\nEDGE | a | b | relates\n[/MAP]"
        assertEquals("Matter is anything with mass.", ChatNotificationPreview.fromAnswer(answer))
        assertNull(ChatNotificationPreview.fromAnswer("<analysis>private"))
        assertNull(ChatNotificationPreview.fromAnswer("```kotlin\nval private = 1\n```"))
    }
    @Test fun boundsLongPreviewsWithoutCuttingSurrogates() {
        val long = "Matter occupies space. ".repeat(80)
        val preview = requireNotNull(ChatNotificationPreview.fromAnswer(long))
        assertTrue(preview.length <= 320)
        assertTrue(preview.endsWith("…"))
        assertTrue(long.startsWith(preview.dropLast(1)))
        val emoji = requireNotNull(ChatNotificationPreview.fromAnswer("a".repeat(318) + "😀" + "b".repeat(20)))
        assertFalse(emoji.dropLast(1).last().isHighSurrogate())
    }
}
