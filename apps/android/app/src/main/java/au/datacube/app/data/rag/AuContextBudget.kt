package au.datacube.app.data.rag

/** Conservative estimated token accounting; not an exact model tokenizer.
 * Retain the current question, citation provenance and structured lines. */
internal object AuContextBudget {
    private val word = Regex("""[\p{L}\p{N}]+|[^\s\p{L}\p{N}]""")
    fun estimate(text: String): Int {
        var count = 0
        for (match in word.findAll(text)) {
            val value = match.value
            count += if (value.any { it.code > 127 }) value.length.coerceAtLeast(1)
                else ((value.length + 2) / 3).coerceAtLeast(1)
        }
        return count
    }
    fun inputTokens(effort: AuEffort, compact: Boolean): Int {
        // Deliberately conservative until per-model tokenizer/context capability is verified.
        val window = if (compact) 4096 else 8192
        val reserve = if (compact) minOf(effort.outputTokens, 1536) else effort.outputTokens
        return (window - reserve - 768).coerceAtLeast(1024)
    }

    fun clip(text: String, maxTokens: Int, maxChars: Int): String {
        val safe = AuChatInputLimits.boundedExcerpt(text, maxChars)
        if (estimate(safe) <= maxTokens) return safe
        var low = 0
        var high = safe.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (estimate(AuChatInputLimits.boundedExcerpt(safe, mid)) <= maxTokens) low = mid else high = mid - 1
        }
        val prefix = AuChatInputLimits.boundedExcerpt(safe, low)
        val boundary = prefix.lastIndexOf(' ')
        return if (boundary >= prefix.length * 3 / 4) prefix.take(boundary).trimEnd() else prefix.trimEnd()
    }

    /** Extract a contiguous source window around the strongest matching sentence.
     * Keep original order and never fabricate facts or splice unrelated sentences. */
    fun reduce(question: String, text: String, tokens: Int, chars: Int): String {
        val body = text.trim()
        if (body.length <= chars && estimate(body) <= tokens) return body
        if (body.contains('|') || body.contains('\n') || body.contains('='))
            return clip(body, tokens, chars) // keep the prefix/header of structured content intact
        val terms = AuIntelligenceRouter.terms(question)
        val sentences = Regex("""[^.!?]+(?:[.!?]+|$)""").findAll(body).toList()
        val best = sentences.maxByOrNull { sentence ->
            AuIntelligenceRouter.terms(sentence.value).count { it in terms }
        }
        if (best == null || AuIntelligenceRouter.terms(best.value).none { it in terms })
            return clip(body, tokens, chars)
        val start = best.range.first
        val preceding = sentences.lastOrNull { it.range.last < start }
        val offset = preceding?.range?.first?.takeIf { start - it < chars / 3 } ?: start
        return clip(body.substring(offset).trim(), tokens, chars)
    }
}
