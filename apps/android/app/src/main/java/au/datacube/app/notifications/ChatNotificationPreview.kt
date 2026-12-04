package au.datacube.app.notifications

import au.datacube.app.data.rag.ModelOutputCleaner
import au.datacube.app.ui.common.AuResponseBlock
import au.datacube.app.ui.common.AuResponseParser

/** Bounded preview of final answer prose; do not serialize document matches,
 * prompts, hidden model thoughts, code fences or visual protocol rows. */
internal object ChatNotificationPreview {
    private const val LIMIT = 320
    private val link = Regex("""\[([^\]]+)]\([^\s)]+\)""")
    private val inlineCode = Regex("""`[^`\n]+`""")
    private val markdown = Regex("""[*_~#]+""")
    fun fromAnswer(answer: String): String? {
        val visible = ModelOutputCleaner.visible(answer, 0)
        val plain = AuResponseParser.parse(visible).filterIsInstance<AuResponseBlock.Prose>()
            .joinToString(" ") { it.text }
            .replace(link, "$1")
            .replace(inlineCode, "")
            .replace(markdown, "")
            .filterNot { it.isISOControl() && !it.isWhitespace() }
            .replace(Regex("\\s+"), " ").trim()
        if (plain.isBlank()) return null
        if (plain.length <= LIMIT) return plain
        val prefix = plain.take(LIMIT - 1).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
        val boundary = prefix.lastIndexOf(' ')
        return (if (boundary >= LIMIT / 2) prefix.take(boundary) else prefix).trimEnd() + "…"
    }
}
