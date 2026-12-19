package au.datacube.app.data.rag

import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Resolve an explicit structural heading against the committed passage index.
 * Topic queries still use bounded retrieval. Never silently turn a multi-heading
 * or ambiguous structural request into a presentation about only its first hit. */
internal object AuPresentationScope {
    class Unavailable(message: String) : IllegalStateException(message)

    private val reference = Regex(
        """^(chapter|unit|section|part|lesson|appendix)\s+([\p{L}\p{N}]+(?:\.[\p{L}\p{N}]+)*)(?:[.:\s]+(.*))?$""",
        RegexOption.IGNORE_CASE
    )
    private val structural = Regex("""^(chapter|unit|section|part|lesson|appendix)\b""", RegexOption.IGNORE_CASE)
    private val numberedSection = Regex("""^(\d+(?:\.\d+){1,4})\s+(.+)$""")
    private val suffix = Regex(
        """\s+(?:of|in|from)\s+(?:this|the|my|current|uploaded)\s+(?:document|pdf|file|book|textbook|notes|material)$""",
        RegexOption.IGNORE_CASE
    )
    private fun normalize(text: String) =
        text.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ")

    data class Heading(val kind: String, val id: String, val title: String) {
        /** Return the matched path prefix, not just the identifier, so different
         * headings with the same number cannot be combined unnoticed. */
        fun matchingPrefix(path: String): String? {
            val components = path.split(" > ")
            for ((i, component) in components.withIndex()) {
                val clean = component.trim().trimStart('#').trim()
                val explicit = AuPresentationScope.reference.matchEntire(clean)
                val numbered = if (kind == "section") AuPresentationScope.numberedSection.matchEntire(clean) else null
                val actualKind = explicit?.groupValues?.get(1)?.let { AuPresentationScope.normalize(it) } ?: if (numbered != null) "section" else continue
                val actualId = explicit?.groupValues?.get(2)?.let { AuPresentationScope.normalize(it) } ?: AuPresentationScope.normalize(numbered!!.groupValues[1])
                val actualTitle = AuPresentationScope.normalize(explicit?.groupValues?.get(3) ?: numbered!!.groupValues[2])
                if (actualKind == kind && actualId == id && (title.isEmpty() || actualTitle == title)) {
                    return AuPresentationScope.normalize(components.take(i + 1).joinToString(" > "))
                }
            }
            return null
        }
    }

    fun heading(scope: String): Heading? {
        val clean = suffix.replace(scope.trim(), "").trim().trimEnd('.', '!', '?').trim()
        if (!structural.containsMatchIn(clean)) return null
        val match = reference.matchEntire(clean)
            ?: throw Unavailable("Specify one indexed chapter, section or other document heading.")
        return Heading(normalize(match.groupValues[1]), normalize(match.groupValues[2]), normalize(match.groupValues[3]))
    }

    /** The index publishes passages in ordinal order. Verify the complete scan
     * and one contiguous heading range before returning any successful result.
     * Memory is limited to one existing index batch plus the caller's output. */
    suspend fun visit(
        heading: Heading,
        expectedCount: Int,
        batchAfter: suspend (Long) -> List<PassageIndexRow>,
        onPassage: suspend (IndexedPassage) -> Unit
    ): Int {
        var after = 0L
        var visited = 0
        var matched = 0
        var prefix: String? = null
        var ended = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val batch = batchAfter(after)
            if (batch.isEmpty()) break
            for (row in batch) {
                currentCoroutineContext().ensureActive()
                check(row.rowId > after && row.passage.ordinal == visited) { "The search index changed. Try again." }
                after = row.rowId
                visited++
                val current = heading.matchingPrefix(row.passage.sectionPath)
                if (current == null) {
                    if (prefix != null) ended = true
                    continue
                }
                if (ended || (prefix != null && prefix != current)) {
                    throw Unavailable("More than one indexed range matches this heading. Specify its exact title.")
                }
                prefix = current
                onPassage(row.passage)
                matched++
            }
        }
        check(visited == expectedCount) { "The search index changed. Try again." }
        if (matched == 0) throw Unavailable("No readable indexed passages match the requested heading. Try its exact title or a topic.")
        return matched
    }
}
