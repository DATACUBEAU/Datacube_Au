package au.datacube.app.data.rag

import java.util.Locale

/** Gist normally chats from the installed AU model's own general knowledge.
 * Only explicit local-library requests can access document metadata/retrieval.
 */
enum class GistIntent { GENERAL, LIBRARY_COUNT, LIBRARY_LIST, DOCUMENT_SEARCH }

object GistRequestRouter {
    private val documentWords = Regex(
        """\b(?:documents?|docs?|pdfs?|files?|uploads?|notes|resumes?|cvs?|reports?)\b"""
    )
    private val personalLibrary = Regex(
        """\b(?:my|mine|i\s+(?:have|uploaded|saved|imported)|do\s+i\s+have|i've|uploaded|imported|saved|on\s+my\s+phone|in\s+(?:the|my)\s+app|my\s+library)\b"""
    )
    private val countWords = Regex(
        """\b(?:how\s+many|number\s+of|count|total|quantity)\b"""
    )
    private val listWords = Regex(
        """\b(?:list|show|name|which|what|display)\b"""
    )
    private val explicitDocumentSearch = Regex(
        """\b(?:search|find|compare|summarize|quote|check|contain|contains|mention|mentions|say|says|about|read|explain|look\s+up|according\s+to|based\s+on|inside|from|in)\b"""
    )

    fun classify(input: String): GistIntent {
        val query = input.lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim()
        if (!documentWords.containsMatchIn(query)) return GistIntent.GENERAL
        val personal = personalLibrary.containsMatchIn(query)
        if (!personal) return GistIntent.GENERAL
        if (countWords.containsMatchIn(query)) return GistIntent.LIBRARY_COUNT
        if (listWords.containsMatchIn(query) &&
            !explicitDocumentSearch.containsMatchIn(query)) return GistIntent.LIBRARY_LIST
        // A personal-document question is never silently treated as general knowledge.
        return GistIntent.DOCUMENT_SEARCH
    }

    fun libraryReply(intent: GistIntent, titles: List<String>): String {
        require(intent == GistIntent.LIBRARY_COUNT || intent == GistIntent.LIBRARY_LIST)
        val count = titles.size
        if (intent == GistIntent.LIBRARY_COUNT) {
            return "You have $count imported document(s) on this device."
        }
        if (count == 0) return "You have no imported documents on this device yet."
        val lines = titles.take(30).mapIndexed { index, title ->
            "${index + 1}. " + title.take(120).replace(Regex("""\s+"""), " ")
        }
        return buildString {
            appendLine("You have $count imported document(s) on this device.")
            append(lines.joinToString("\n"))
            if (count > lines.size) append("\nAnd ${count - lines.size} more in your document library.")
        }
    }
}

object GistPrompt {
    /** Recent pairs supply context to follow-ups; they are not evidence of facts. */
    fun build(question: String, previous: List<Pair<String, String>>, compact: Boolean = false, effort: AuEffort = AuEffort.BALANCED): String {
        AuChatInputLimits.requireQuestion(question)
        val history = AuConversationContext.select(question, previous.map { RagTurn(it.first, it.second) }, if (compact) minOf(3, effort.historyLimit) else effort.historyLimit)
        val fast = effort == AuEffort.FAST
        return buildString {
            appendLine("Answer directly from general knowledge without searching imported documents. No internet access.")
            val teaching = AuTeachingPolicy.plan(question)
            if (teaching.level != AuTeachingPolicy.Level.AUTO) appendLine(teaching.instruction())
            appendLine("Answer the current user message, not an earlier request.")
            appendLine("Do not invent facts, citations or access to files.")
            val available = (10_000 - length - question.length - 100).coerceAtLeast(0)
            // History must not crowd the current request out of a small model.
            // These are estimated input tokens, not a native tokenizer.
            val historyBudget = minOf(if (fast || compact) 512 else 1024,
                (AuContextBudget.inputTokens(effort, compact) -
                    AuContextBudget.estimate(toString()) - AuContextBudget.estimate(question) - 96).coerceAtLeast(0))
            val selected = mutableListOf<String>()
            var used = 0
            var usedTokens = 0
            val queryTerms = AuIntelligenceRouter.terms(question)
            for ((index, turn) in history.withIndex().toList().asReversed()) {
                val remaining = historyBudget - usedTokens - 16 // reserve the two role labels
                if (remaining < 32 || available - used < 48) break
                val user = AuContextBudget.clip(turn.question, minOf(remaining / 3, 100),
                    if (fast || compact) 180 else 300)
                val answerTokens = remaining - AuContextBudget.estimate(user)
                val answerChars = if (fast || compact) 260 else 520
                // Keep recent turns contiguous; for older relevant turns retain a
                // source window around the query rather than always taking its prefix.
                val answer = if (index >= history.size - 2)
                    AuContextBudget.clip(turn.answer, answerTokens, answerChars)
                else AuContextBudget.reduce(queryTerms, turn.answer, answerTokens, answerChars)
                if (user.isBlank() || answer.isBlank()) continue
                val row = "User: " + user + "\nAU: " + answer + "\n"
                val tokens = AuContextBudget.estimate(row)
                if (used + row.length > available || usedTokens + tokens > historyBudget) break
                selected.add(0, row)
                used += row.length
                usedTokens += tokens
            }
            if (selected.isNotEmpty()) {
                appendLine("RECENT CHAT (context, not external evidence):")
                selected.forEach { append(it) }
            }
            appendLine("CURRENT USER MESSAGE:")
            appendLine(question.trim())
        }.also { check(it.length <= 10_000) { "Chat context exceeds the prompt budget." } }
    }
}
