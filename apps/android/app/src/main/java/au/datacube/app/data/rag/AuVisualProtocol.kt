package au.datacube.app.data.rag

/** One registry for streaming, rendering and general-answer visual completion. */
internal object AuVisualProtocol {
    private val callTag = Regex("""@call:(auto|flow|tree|map|workflow|sketch|bar|pie|formula|steps|plot|scatter|timeline|people|motion)\b""", RegexOption.IGNORE_CASE)

    fun callRanges(text: String): List<IntRange> = callTag.findAll(text).map { it.range }.toList()

    fun latestRequest(question: String): String =
        question.substringAfter("\nCurrent request: ", question).substringBefore("\nAdapt the previous explanation")

    fun selectedCall(question: String): String? = callTag.findAll(latestRequest(question))
        .lastOrNull()?.groupValues?.get(1)?.lowercase(java.util.Locale.ROOT)

    fun stripCall(question: String): String = callTag.replace(question, "").trim()

    /** Search the user's topic and request, without format directives or wrapper instructions. */
    fun retrievalText(question: String): String {
        val latest = latestRequest(question)
        if (latest == question) return stripCall(question)
        val topic = question.substringBefore("\nCurrent request: ").removePrefix("Previous topic: ")
        return listOf(stripCall(topic), stripCall(latest)).filter { it.isNotBlank() }.distinct().joinToString("\n")
    }

    val blockTags = listOf("DIAGRAM","SKETCH","WORKFLOW","FLOW","BOX","BAR","PIE","FORMULA","TREE","STEPS","MAP","PLOT","SCATTER","TIMELINE","PEOPLE","CALC")
    val singleTags = listOf("SCIENCE","SIM")
    val visualTags = blockTags + singleTags
    private val alternatives = blockTags.joinToString("|")
    val open = Regex("^\\[(" + alternatives + ")](?:\\s.*)?$")
    val blockMarker = Regex("^\\[(" + alternatives + ")](?:.*)$")
    val marker = Regex("^\\[/?(?:" + (visualTags + "STEP").joinToString("|") + ")](?:.*)$")
    private val hasVisualOrFence = Regex("(?im)^\\s*(?:\\[(?:" + visualTags.filterNot { it == "CALC" }.joinToString("|") + ")]|\\x60\\x60\\x60)")
    private val refusal = Regex("(?i)\\b(?:cannot help|can't help|unable to answer|could not answer|cannot answer|can't answer|not enough information|insufficient information)\\b")

    fun missingDirective(answer: String, tag: String, key: String): String? {
        require(tag in singleTags)
        val visible = ModelOutputCleaner.visible(answer,0).trim()
        if (visible.length < 20 || answer.length > 11_800 ||
            hasVisualOrFence.containsMatchIn(visible) || refusal.containsMatchIn(visible)) return null
        return "\n\n[" + tag + "] " + key
    }
}
