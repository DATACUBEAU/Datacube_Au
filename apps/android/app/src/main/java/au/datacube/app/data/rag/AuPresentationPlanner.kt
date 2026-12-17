package au.datacube.app.data.rag

/**
 * Converts a bounded, source-grounded document digest into an ordered teaching outline.
 * This planner selects presentation structure and an available visual contract; it does not
 * generate facts, geometry, images, or model output.
 */
internal object AuPresentationPlanner {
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
        val sourceComplete: Boolean
    )

    private val heading = Regex("""^#{1,4}\\s+(.{3,90})$""")
    private val paragraphBreak = Regex("""\\n\\s*\\n""")
    private val visualHints = listOf(
        "timeline" to Regex("""\\b(?:history|historical|chronolog|year|century|era|period)\\b""", RegexOption.IGNORE_CASE),
        "formula" to Regex("""\\b(?:equation|formula|calculate|mathematical|algebra|velocity|force)\\b""", RegexOption.IGNORE_CASE),
        "flow" to Regex("""\\b(?:process|cycle|stage|sequence|step|procedure|workflow)\\b""", RegexOption.IGNORE_CASE),
        "tree" to Regex("""\\b(?:classif|category|type of|kind of|structure|hierarch|component|part of)\\b""", RegexOption.IGNORE_CASE),
        "people" to Regex("""\\b(?:communication|behaviour|behavior|social|human|person|people|movement)\\b""", RegexOption.IGNORE_CASE),
        "sketch" to Regex("""\\b(?:anatom|cell|organ|spatial|shape|wave|diagram|circuit|molecule)\\b""", RegexOption.IGNORE_CASE),
        "map" to Regex("""\\b(?:relationship|interact|depend|connect|cause|effect|system|network)\\b""", RegexOption.IGNORE_CASE)
    )

    fun plan(
        digest: String,
        requestedVisual: String = "auto",
        maxSections: Int = 8,
        sourceComplete: Boolean = true
    ): Plan {
        require(maxSections in 2..8)
        val clean = digest.trim()
        require(clean.isNotBlank()) { "A readable document digest is required." }
        val blocks = clean.split(paragraphBreak).map(String::trim).filter(String::isNotBlank)
        val sections = blocks.take(maxSections).mapIndexed { index, block ->
            val firstLine = block.lineSequence().firstOrNull().orEmpty().trim()
            val headingTitle = heading.matchEntire(firstLine)?.groupValues?.get(1)?.trim()
            val title = (headingTitle ?: firstLine.take(72).trimEnd('.', ':', ';'))
                .ifBlank { "Key idea ${index + 1}" }
            val evidence = if (headingTitle != null) block.lineSequence().drop(1).joinToString(" ").trim().ifBlank { block } else block
            val visual = when (requestedVisual.lowercase()) {
                "auto", "" -> chooseVisual(block)
                "flow", "tree", "map", "sketch", "formula", "timeline", "people" -> requestedVisual.lowercase()
                else -> "auto"
            }.let { if (it == "auto") chooseVisual(block) else it }
            Section(
                index = index + 1,
                title = title,
                objective = "Explain the central idea and how it connects to the preceding section.",
                sourceEvidence = evidence.take(1_200),
                visual = visual
            )
        }
        return Plan(
            title = clean.lineSequence().firstOrNull()?.take(80)?.ifBlank { "Document presentation" } ?: "Document presentation",
            sections = sections,
            sourceComplete = sourceComplete
        )
    }

    private fun chooseVisual(text: String): String =
        visualHints.firstOrNull { it.second.containsMatchIn(text) }?.first ?: "map"
}
