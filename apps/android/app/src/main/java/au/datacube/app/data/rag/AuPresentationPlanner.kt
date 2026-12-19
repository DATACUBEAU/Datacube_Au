package au.datacube.app.data.rag

/**
 * Converts a bounded, source-grounded document digest into an ordered teaching outline.
 * This planner selects presentation structure and an available visual contract; it does not
 * generate facts, geometry, images, or model output.
 */
internal object AuPresentationPlanner {
    const val VERSION = 2
    internal const val MAX_EVIDENCE_CHARS = 1_200
    data class Section(
        val index: Int,
        val title: String,
        val objective: String,
        val sourceEvidence: String,
        val visual: String
    )

    data class Plan(
        val title: String,
        val sections: List<Section>,
        // Completion of digest processing is a caller assertion, not proof that
        // the digest represents every fact in the original document.
        val digestProcessingComplete: Boolean,
        val retainedEvidenceChunks: Int,
        val totalEvidenceChunks: Int
    ) {
        val digestEvidenceComplete: Boolean get() = retainedEvidenceChunks == totalEvidenceChunks
        // Retained for callers of the original planner. This refers to digest
        // processing AND planner retention, never generated presentation coverage.
        val sourceComplete: Boolean get() = digestProcessingComplete && digestEvidenceComplete
    }

    private val heading = Regex("""^#{1,4}\s+(.{3,90})$""")
    private val paragraphBreak = Regex("""\n\s*\n""")
    private val visualHints = listOf(
        "timeline" to Regex("""\b(?:history|historical|chronolog|year|century|era|period)\b""", RegexOption.IGNORE_CASE),
        "formula" to Regex("""\b(?:equation|formula|calculate|mathematical|algebra|velocity|force)\b""", RegexOption.IGNORE_CASE),
        "flow" to Regex("""\b(?:process|cycle|stage|sequence|step|procedure|workflow)\b""", RegexOption.IGNORE_CASE),
        "sketch" to Regex("""\b(?:anatom|cell|organ|spatial|shape|wave|diagram|circuit|molecule)\b""", RegexOption.IGNORE_CASE),
        "tree" to Regex("""\b(?:classif|category|type of|kind of|structure|hierarch|component|part of)\b""", RegexOption.IGNORE_CASE),
        "people" to Regex("""\b(?:communication|behaviour|behavior|social|human|person|people|movement)\b""", RegexOption.IGNORE_CASE),
        "map" to Regex("""\b(?:relationship|interact|depend|connect|cause|effect|system|network)\b""", RegexOption.IGNORE_CASE)
    )

    fun plan(
        digest: String,
        requestedVisual: String = "auto",
        maxSections: Int = 8,
        sourceComplete: Boolean = false
    ): Plan {
        require(maxSections in 2..8)
        val clean = digest.trim()
        require(clean.isNotBlank()) { "A readable document digest is required." }
        val blocks = clean.split(paragraphBreak).map(String::trim).filter(String::isNotBlank)
        // Split oversized blocks without discarding the tail. Group adjacent small
        // blocks where necessary before sampling. The digest is already bounded
        // by the upstream map/reduce pipeline; this is not another retrieval pass.
        val chunks = blocks.flatMap(::splitEvidence)
        val grouped = if (chunks.size <= maxSections) chunks else groupAdjacent(chunks)
        // If the input still exceeds the section budget, choose evenly spaced
        // groups in source order including the first and last. Expose omissions.
        val retainedIndices = if (grouped.size <= maxSections) grouped.indices.toList()
        else (0 until maxSections).map { slot ->
            (slot.toLong() * (grouped.size - 1) / (maxSections - 1)).toInt()
        }
        val sections = retainedIndices.mapIndexed { index, groupIndex ->
            val block = grouped[groupIndex]
            val firstLine = block.lineSequence().firstOrNull().orEmpty().trim()
            val headingTitle = heading.matchEntire(firstLine)?.groupValues?.get(1)?.trim()
            val title = (headingTitle ?: firstLine.take(72).trimEnd('.', ':', ';'))
                .ifBlank { "Key idea ${index + 1}" }
            val visual = when (requestedVisual.lowercase(java.util.Locale.ROOT)) {
                "flow", "tree", "map", "workflow", "sketch", "bar", "pie", "formula",
                "steps", "plot", "scatter", "timeline", "people", "motion" ->
                    requestedVisual.lowercase(java.util.Locale.ROOT)
                else -> chooseVisual(block)
            }
            Section(
                index = index + 1,
                title = title,
                objective = "Explain the central idea using the supplied evidence.",
                sourceEvidence = block,
                visual = visual
            )
        }
        return Plan(
            title = clean.lineSequence().firstOrNull()?.take(80)?.ifBlank { "Document presentation" } ?: "Document presentation",
            sections = sections,
            digestProcessingComplete = sourceComplete,
            retainedEvidenceChunks = retainedIndices.size,
            totalEvidenceChunks = grouped.size
        )
    }

    private fun splitEvidence(text: String): List<String> = buildList {
        var start = 0
        while (start < text.length) {
            var end = minOf(start + MAX_EVIDENCE_CHARS, text.length)
            if (end < text.length) {
                val boundary = text.lastIndexOf(' ', end - 1)
                if (boundary >= start + MAX_EVIDENCE_CHARS * 3 / 4) end = boundary + 1
                if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
            }
            add(text.substring(start, end))
            start = end
        }
    }

    private fun groupAdjacent(chunks: List<String>): List<String> {
        val groups = mutableListOf<String>()
        for (chunk in chunks) {
            val last = groups.lastOrNull()
            if (last != null && last.length + 2 + chunk.length <= MAX_EVIDENCE_CHARS) {
                groups[groups.lastIndex] = "$last\n\n$chunk"
            } else groups.add(chunk)
        }
        return groups
    }

    private fun chooseVisual(text: String): String =
        visualHints.firstOrNull { it.second.containsMatchIn(text) }?.first ?: "map"
}
