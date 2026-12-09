package au.datacube.app.ui.documents

import java.util.Locale

/** A source-exact recall card, not a model-generated answer. */
internal data class QuickReviewCard(
    val prompt: String,
    val source: String,
    val page: Int?,
    val originalQuestion: Boolean
)

internal object QuickReviewBuilder {
    private val command = Regex("^(define|explain|describe|list|state|compare|contrast|calculate|discuss|outline|identify|derive|prove|differentiate)\\b", RegexOption.IGNORE_CASE)
    private val words = Regex("[\\p{L}][\\p{L}'’-]{4,}")
    private val ignored = setOf("which", "these", "those", "there", "their", "would", "should", "could", "because", "however", "following")

    fun build(text: String?, limit: Int = 5): List<QuickReviewCard> {
        require(limit in 1..5)
        val snippets = sourceSnippets(text, minChars = 8)
        val explicit = snippets.mapNotNull { snippet ->
            val source = snippet.text.trim()
            if (source.length !in 8..700 || source.none(Char::isLetter) ||
                (!source.endsWith("?") && !command.containsMatchIn(source))) null
            else QuickReviewCard(source, source, snippet.page, true)
        }
        val recall = snippets.mapNotNull { snippet ->
            val source = snippet.text.trim()
            // Avoid inventing an answer for a question list or using a truncated fragment.
            if (source.length !in 35..700 || !source.endsWith(".") ||
                command.containsMatchIn(source) || source.split(Regex("\\s+")).size < 6) return@mapNotNull null
            val term = words.findAll(source)
                .filter { it.value.lowercase(Locale.ROOT) !in ignored }
                .maxByOrNull { it.value.length } ?: return@mapNotNull null
            QuickReviewCard("Complete the statement: " + source.replaceRange(term.range, "_____"),
                source, snippet.page, false)
        }
        return (explicit + recall).distinctBy { it.source.lowercase(Locale.ROOT) }.take(limit)
    }
}
