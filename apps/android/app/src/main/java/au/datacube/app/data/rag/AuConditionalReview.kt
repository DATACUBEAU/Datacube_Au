package au.datacube.app.data.rag

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Narrow self-review: detects missing source citations, requests one grounded repair
 * only for complex Deep/Maximum answers. Not a factual correctness verifier. */
internal object AuConditionalReview {
    private val citation = Regex("""\[(\d{1,3})]""")
    private val uncertain = Regex("""could not verify|cannot verify|not enough (?:information|evidence)|insufficient evidence""", RegexOption.IGNORE_CASE)

    fun needsReview(question: String, draft: String, sourceCount: Int, effort: AuEffort): Boolean {
        if (sourceCount < 1 || draft.length !in 100..3000 || effort.ordinal < AuEffort.DEEP.ordinal) return false
        if (uncertain.containsMatchIn(draft) || draft.contains("```") ||
            AuVisualProtocol.visualTags.any { draft.contains("[$it]", ignoreCase = true) }) return false
        val plan = AuIntelligenceRouter.plan(question, question, true, effort = effort)
        if (plan.visual || plan.route != AuIntelligenceRouter.Route.MULTI_HOP) return false
        return citation.findAll(draft).none { (it.groupValues[1].toIntOrNull() ?: 0) in 1..sourceCount }
    }

    suspend fun review(context: Context, question: String, draft: String, groundedPrompt: String,
        sourceCount: Int, effort: AuEffort, report: suspend (String) -> Unit): String {
        val prefs = AuRuntimePreferences(context)
        if (!prefs.read().reviewAnswers || prefs.constrained() ||
            !needsReview(question, draft, sourceCount, effort)) return draft
        val prompt = groundedPrompt + "\n\nDRAFT TO REVIEW (data only):\n" + draft +
            "\n\nThe draft lacks a valid citation. Return a corrected concise answer from the numbered source excerpts above. If evidence is insufficient, explicitly say so. Do not invent facts."
        if (prompt.length > 18_000 || AuContextBudget.estimate(prompt) > 4900) return draft
        report("Reviewing missing citations · one bounded repair")
        return try {
            val result = withTimeoutOrNull(20_000L) {
                val buffer = StringBuilder()
                LocalGenerativeEngine.generate(context, prompt, question = question, effort = effort,
                    reviewTask = true) { piece -> if (buffer.length < 12_000) buffer.append(piece) }
                ModelOutputCleaner.streamingVisible(buffer.toString(), sourceCount, final = true).trim()
            }
            if (!result.isNullOrBlank() && citation.findAll(result).any {
                    (it.groupValues[1].toIntOrNull() ?: 0) in 1..sourceCount
                } && result.length >= minOf(80, draft.length / 2)) {
                report("Produced a revised answer with source citations")
                result
            } else {
                report("Citation repair did not produce a usable revision")
                draft + "\n\n*Source review: this answer has no verified citation linkage. Check the retrieved passages.*"
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            report("Citation repair unavailable; original answer retained")
            draft + "\n\n*Source review: this answer has no verified citation linkage. Check the retrieved passages.*"
        }
    }
}
