package au.datacube.app.ui.common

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
        // Keep the actual answer, do not pretend the visual was delivered.
        val note = "\n\n*The requested visual could not be rendered from this response.*"
        return Result(if (refusal.containsMatchIn(answer) || answer.contains("visual could not be rendered", true) ||
            answer.length + note.length > 12_000) answer else answer + note,
            "Requested visual unavailable · retained answer")
    }
}
