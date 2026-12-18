package au.datacube.app.data.rag

/** Explicit document-to-presentation commands; ordinary diagram/summary requests
 * keep their existing chat path. Unknown scope is never promoted to full coverage. */
internal object AuPresentationIntent {
    data class Request(val scope: String?, val visual: String) {
        val wholeDocument: Boolean get() = scope == null
    }

    private val tag = Regex("""@call:(auto|flow|tree|map|workflow|sketch|bar|pie|formula|steps|plot|scatter|timeline|people|motion)\b""", RegexOption.IGNORE_CASE)
    private val action = Regex(
        """^(?:(?:please|can you|could you|would you)\s+)*(?:(?:create|make|generate|build|prepare|give me|turn .+? into)\s+(?:me\s+)?(?:a\s+|an\s+|some\s+)?(?:visual\s+)?(?:presentation|slide deck|slideshow|slides)\b|(?:visually teach|teach me visually|present visually)\b)""",
        RegexOption.IGNORE_CASE
    )
    private val wholeReference = Regex(
        """^(?:(?:of|from|about|on|using|for|based on)\s+)?(?:this|the|my|uploaded|entire|whole|current|all of the)\s+(?:(?:entire|whole|uploaded|current)\s+)?(?:document|pdf|file|book|textbook|notes|material)\s*[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val scopePrefix = Regex("""^(?:of|from|about|on|using|for|based on)\s+""", RegexOption.IGNORE_CASE)

    fun parse(question: String): Request? {
        val selected = tag.findAll(question).lastOrNull()?.groupValues?.get(1)?.lowercase(java.util.Locale.ROOT) ?: "auto"
        val text = tag.replace(question, "").trim()
        val match = action.find(text) ?: return null
        val tail = text.substring(match.range.last + 1).trim().trimEnd('.', '!', '?').trim()
        // "Turn chapter 4 into a presentation" embeds scope in the verb phrase.
        val embedded = Regex("""\bturn\s+(.+?)\s+into\b""", RegexOption.IGNORE_CASE).find(match.value)
            ?.groupValues?.get(1)?.trim()
        val raw = embedded ?: tail
        val scope = if (raw.isEmpty() || wholeReference.matches(raw)) null
            else scopePrefix.replaceFirst(raw, "").trim().replace(Regex("""^(?:me|the|this)\s+(?=(?:chapter|unit|part|section|lesson)\b)""", RegexOption.IGNORE_CASE), "")
                .take(300).ifBlank { raw.take(300) }
        return Request(scope, selected)
    }
}
