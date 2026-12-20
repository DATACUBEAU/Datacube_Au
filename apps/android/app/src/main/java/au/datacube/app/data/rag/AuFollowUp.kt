package au.datacube.app.data.rag

import java.util.Locale

/** Conversation supplies context, never independent evidence. */
object AuFollowUp {
    data class Resolution(val query: String, val contextual: Boolean = false, val reply: String? = null)
    private val continuation = setOf("go on","continue","carry on","okay go on","ok go on","yes go on","proceed","yes","okay","ok","sure","tell me more","more","explain more","and then","what next","guide me","guide me through","guide me through it","show me how","help me understand")
    private val delegated = Regex("""^(?:(?:okay|ok|yes)\s+)?(?:you (?:choose|decide|pick)|(?:just )?(?:go with|choose|pick|select|do) (?:any(?:one|thing)?|whichever|whatever|what) (?:you think (?:is )?(?:best|better)|you (?:prefer|recommend)|is best)|(?:whatever|whichever) (?:you think is best|you recommend)|(?:just )?(?:choose|pick) (?:the best|for me))$""")
    private val revision = Regex("""^(?:please\s+)?(?:explain (?:it|this|that) (?:more simply|in simple terms|simply|again|in more detail|step by step)|simplify (?:it|this|that)|make (?:it|this|that) (?:simpler|shorter|clearer|more detailed)|(?:show|give|draw|create|use|add) (?:me )?(?:a |an )?(?:diagram|visual|illustration|stick figure|human figure|example|worked example|graph|chart|concept map|simulation)(?: (?:of|for|to explain) (?:it|this|that))?|(?:explain|illustrate) (?:it|this|that) (?:with|using) (?:a |an )?(?:diagram|visual|example|stick figure|person)|why is that|how does (?:it|that|this) work|what does (?:it|that|this) mean|give (?:me )?another example|show (?:me )?another example|use text only|without diagrams|no diagrams|no visuals)$""")
    private val completeness = setOf("is that it","is that all","anything else","is there more")
    private val choiceLine = Regex("""^\s*(?:#{1,6}\s+)?(?:[-*]\s+)?(?:\*\*)?(?:(?:section|option|part)\s+)?([A-Da-d]|[1-4])[.)\s:–-]+(.{3,100})$""")
    private val selection = Regex("""^(?:(?:okay|ok|yes)\s+)?(?:(?:go on with|continue with|explain|choose)\s+)?(?:section|option|part)\s+([a-d1-4])$""")
    private fun normalized(text: String) = AuVisualProtocol.stripCall(text).lowercase(Locale.ROOT).replace(Regex("""[?!.,]+""")," ").replace(Regex("""\s+""")," ").trim()

    internal fun choices(answer: String): List<Pair<String,String>> =
        answer.takeLast(4000).lineSequence().mapNotNull { line ->
            val m = choiceLine.matchEntire(line) ?: return@mapNotNull null
            m.groupValues[1].uppercase(Locale.ROOT) to m.groupValues[2].replace("**","").trim().take(100)
        }.distinctBy { it.first }.take(4).toList()

    fun resolve(question: String, previous: List<RagTurn>, documentScope: Boolean): Resolution {
        val q = normalized(question)
        val call = AuVisualProtocol.selectedCall(question)
        val formatOnly = call != null && call != "auto" && q in setOf("", "show me", "show it", "explain it", "explain this", "explain that", "draw it", "illustrate it", "use this", "use that")
        val shorthand = when (q) {
            "diagram", "visual" -> "Show me a diagram"
            "simpler", "simplify" -> "Explain it simply"
            "shorter" -> "Make it shorter"
            else -> null
        }
        val revisionRequest = q in setOf("show a visual explanation", "show me a visual explanation", "give me visuals", "show visuals", "explain visually", "show it visually") || revision.matches(q) || formatOnly || shorthand != null
        fun withCurrentCall(task: String): String =
            AuVisualProtocol.stripCall(task) + if (call == null) "" else " @call:" + call
        fun anchoredTopic(turn: RagTurn): String = AuVisualProtocol.stripCall(
            turn.question.substringBefore("\nCurrent request: ").removePrefix("Previous topic: ")
        ).take(1600)
        fun contextualize(turn: RagTurn): Resolution = Resolution(
            "Previous topic: " + anchoredTopic(turn) +
                "\nCurrent request: " + (shorthand?.let(::withCurrentCall) ?: question.trim()) +
                "\nAdapt the previous explanation to the current request; do not repeat unrelated material.", true)
        val last = previous.lastOrNull { it.answer.isNotBlank() && it.question.isNotBlank() }
        val options = choices(last?.answer.orEmpty())
        val requested = selection.matchEntire(q)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
        val delegate = delegated.matches(q) || q in setOf("anyone you think is best","anything you think is best","whatever is best","you know best","recommend one","go with anyone i think that is best","just go with anyone i think that is best")
        val chosen = if (delegate) options.firstOrNull() else options.firstOrNull { it.first == requested }
        if (chosen != null) {
            val task = if (documentScope) when (chosen.second) {
                "Key concepts" -> "Summarize the key concepts in this document"
                "Section-by-section explanation" -> "Outline the sections of this document"
                "Practice questions" -> "Create practice questions from this document"
                else -> "Explain " + chosen.second
            } else "Explain " + chosen.second + " for " + previous.asReversed().firstOrNull {
                normalized(it.question) !in continuation && normalized(it.question) !in completeness && !delegated.matches(normalized(it.question))
            }?.question.orEmpty().take(240)
            return Resolution(withCurrentCall(if (delegate) task + ". Choose this as the next step and briefly explain why." else task), true)
        }
        if (requested != null) return Resolution(question)
        if (delegate) {
            if (last == null) return Resolution(question,reply="What topic would you like help with?")
            return Resolution(withCurrentCall("Recommend and explain one useful next step for: " + anchoredTopic(last).take(300) + ". Use the previous answer to avoid repeating completed material."),true)
        }
        if (q in completeness && last != null) return Resolution(question,true,reply=if (documentScope)
            "There may be more to explore. What would help you most?\nA. Key concepts\nB. Section-by-section explanation\nC. Practice questions"
            else "We can explore this further. What would help you most?\nA. Examples\nB. A deeper explanation\nC. Practical applications")
        if (last == null && revisionRequest) return Resolution(question,reply="What topic would you like me to explain or illustrate?")
        if (last != null && revisionRequest) return contextualize(last)
        if (q !in continuation) return Resolution(question)
        if (last == null) return Resolution(question,reply="What would you like me to continue with?")
        val offer = Regex("""(?i)\b(?:would you like (?:me )?to|shall we|want to|should we)\s+([^?\n]{3,180})\?\s*$""")
            .find(last.answer.takeLast(240).trim())?.groupValues?.get(1)
        if (offer != null && options.size < 2 && !Regex("""(?i)\bor\b""").containsMatchIn(offer)) {
            return Resolution(withCurrentCall("Continue the topic " + anchoredTopic(last).take(240) +
                ". Explain this next point in context: " + AuVisualProtocol.stripCall(offer)), true)
        }
        if (options.size > 1 && (last.answer.contains('?') || last.answer.contains("choose",true) || last.answer.contains("would you like",true))) {
            return Resolution(question,true,reply="Which would you like me to continue with?\n"+
                options.joinToString("\n") { (key,label) -> "$key. $label" })
        }
        if (last.answer.takeLast(600).contains('?') && Regex("""\b(?:or|which)\b""", RegexOption.IGNORE_CASE).containsMatchIn(last.answer.takeLast(600)) && q in setOf("yes","okay","ok","sure","go on","continue","okay go on","ok go on","yes go on","proceed")) {
            return Resolution(question,true,reply="Which part would you like me to continue with?")
        }
        val anchor = previous.asReversed().firstOrNull { normalized(it.question) !in continuation && normalized(it.question) !in completeness } ?: last
        return contextualize(anchor)
    }
}
