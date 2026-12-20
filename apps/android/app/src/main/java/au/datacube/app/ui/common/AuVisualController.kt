package au.datacube.app.ui.common

import au.datacube.app.data.rag.ModelOutputCleaner
import au.datacube.app.data.rag.AuTeachingPolicy
import au.datacube.app.data.rag.AuVisualPlan

/** Validate the actual native renderer's output, rather than the presence of a tag.
 * Never manufacture numeric data or a diagram from unsupported facts. */
internal object AuVisualController {
    data class Result(val answer: String, val event: String? = null)

    private fun matches(block: AuResponseBlock, selection: AuVisualPlan.Selection): Boolean {
        selection.template?.let { return block is AuResponseBlock.Science && block.template == it }
        selection.simulation?.let { return block is AuResponseBlock.Simulation && block.kind == it }
        return when (selection.kind) {
            AuVisualPlan.Kind.FLOW -> block is AuResponseBlock.Flow
            AuVisualPlan.Kind.TREE -> block is AuResponseBlock.Tree
            AuVisualPlan.Kind.WORKFLOW -> block is AuResponseBlock.Workflow
            AuVisualPlan.Kind.SKETCH -> block is AuResponseBlock.Sketch || block is AuResponseBlock.ProjectileIllustration
            AuVisualPlan.Kind.BAR -> block is AuResponseBlock.BarChart
            AuVisualPlan.Kind.PIE -> block is AuResponseBlock.PieChart
            AuVisualPlan.Kind.FORMULA -> block is AuResponseBlock.Formula
            AuVisualPlan.Kind.STEPS -> block is AuResponseBlock.Steps
            AuVisualPlan.Kind.MAP -> block is AuResponseBlock.RelationshipMap
            AuVisualPlan.Kind.PLOT -> block is AuResponseBlock.NumericPlot && !block.data.scatter
            AuVisualPlan.Kind.SCATTER -> block is AuResponseBlock.NumericPlot && block.data.scatter
            AuVisualPlan.Kind.TIMELINE -> block is AuResponseBlock.Timeline
            AuVisualPlan.Kind.PEOPLE -> block is AuResponseBlock.People
            AuVisualPlan.Kind.AUTO -> false
        }
    }
    /** Strict one-block validation for callers that separate prose and payload.
     * This establishes renderer compatibility, not factual grounding. */
    fun validates(selection: AuVisualPlan.Selection, payload: String): Boolean =
        AuResponseParser.parse(payload).singleOrNull()?.let { matches(it, selection) } == true

    // Only recover a missing terminator when the entire payload passes the native parser.
    fun finishStream(raw: String, sourceCount: Int): String {
        val answer = ModelOutputCleaner.streamingVisible(raw, sourceCount, final = true).trim()
        val warning = "An incomplete visual could not be rendered. Regenerate to try again."
        if (!answer.endsWith(warning)) return answer
        val prose = answer.removeSuffix(warning).trim()
        val tag = Regex("""(?im)^\s*\[(MAP|TREE|SKETCH|WORKFLOW|FORMULA|TIMELINE|PEOPLE)]""")
            .findAll(ModelOutputCleaner.visible(raw, sourceCount)).lastOrNull()?.groupValues?.get(1)?.uppercase()
        if (tag != null) {
            val candidate = runCatching {
                ModelOutputCleaner.streamingVisible(raw.trimEnd() + "\n[/$tag]", sourceCount, final = true).trim()
            }.getOrNull()
            val payload = candidate?.removePrefix(prose)?.trim()
            if (candidate != null && candidate.length <= 12000 && payload != null &&
                validates(AuVisualPlan.Selection(AuVisualPlan.Kind.valueOf(tag)), payload)) return candidate
        }
        return prose.ifBlank { "The diagram was cut off. Which part should I focus on?" }
    }

    private val numbered = Regex("""^\s*(\d{1,2})[.)]\s+(.+)$""")
    private val refusal = Regex("""\b(?:not enough (?:information|data|evidence)|insufficient (?:information|data|evidence)|could not verify|cannot verify|cannot (?:create|provide)|unable to)\b""", RegexOption.IGNORE_CASE)
    fun complete(question: String, answer: String): Result {
        if (AuTeachingPolicy.plan(question).visual != AuTeachingPolicy.Visual.REQUESTED) return Result(answer)
        val selection = AuVisualPlan.select(question)
        if (AuResponseParser.parse(answer).any { matches(it, selection) })
            return Result(answer, "Validated native visual")
        // Only an explicitly requested flow can be recovered from a single
        // contiguous ordered list. Retain its exact labels and citation numbers.
        if (selection.kind == AuVisualPlan.Kind.FLOW && selection.template == null &&
            selection.simulation == null && !answer.contains('[' + "FLOW") &&
            !answer.contains("```") && !refusal.containsMatchIn(answer)) {
            val lines = answer.lines()
            val positions = lines.indices.filter { numbered.matches(lines[it]) }
            if (positions.size in 2..6 && positions.zipWithNext().all { (a,b) -> b == a + 1 }) {
                val rows = positions.map { numbered.matchEntire(lines[it])!! }
                if (rows.map { it.groupValues[1].toInt() } == (1..rows.size).toList() &&
                    rows.all { it.groupValues[2].length in 1..220 && !it.groupValues[2].contains('|') &&
                        !it.groupValues[2].contains("[/") }) {
                    val repaired = (lines.take(positions.first()) + "[FLOW] Process" +
                        rows.map { it.groupValues[2] } + "[/FLOW]" + lines.drop(positions.last()+1)).joinToString("\n")
                    if (repaired.length <= 12_000 && AuResponseParser.parse(repaired).any { matches(it, selection) })
                        return Result(repaired, "Rendered flowchart from the supplied ordered steps")
                }
            }
        }
        if (selection.kind == AuVisualPlan.Kind.MAP && !refusal.containsMatchIn(answer)) {
            AuChatVisuals.topicMap(answer)?.let { map ->
                if (answer.length + map.length + 2 <= 12000)
                    return Result(answer + "\n\n" + map, "Mapped the answer headings")
            }
        }
        if (answer.startsWith("The diagram was cut off.")) return Result(answer)
        // Keep the actual answer, do not pretend the visual was delivered.
        val note = "\n\nThe requested visual could not be rendered from this response."
        return Result(if (refusal.containsMatchIn(answer) || answer.contains("visual could not be rendered", true) ||
            answer.length + note.length > 12_000) answer else answer + note,
            "Requested visual unavailable · retained answer")
    }
}
