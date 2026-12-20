package au.datacube.app.ui.common

import au.datacube.app.data.rag.AuTeachingPolicy
import au.datacube.app.data.rag.AuVisualPlan
import au.datacube.app.data.rag.AuVisualProtocol
import au.datacube.app.data.rag.RagTurn

/** Local transformations only. A chart consumes a complete set of explicit user pairs.
 * A topic map is an index of headings in the preceding answer, never new evidence. */
internal object AuChatVisuals {
    private val pair = Regex("""([\p{L}][\p{L} .'-]{0,55}?)\s*(?:[:=|]|\s)\s*(\d+(?:\.\d+)?)(%?)""")
    private val chartPrefix = Regex("""(?i)^(?:(?:please |show me |make |create |draw |a )*)(?:pie|bar) chart(?: of| for)?\s*:?\s*""")
    private val heading = Regex("""(?m)^\s*(?:[-*•] )?(?:\*\*([^*\n]{2,36})\*\*|#{1,4} ([^\n]{2,36}))\s*:?[ \t]*$""")
    private val generic = Regex("""(?i)^(?:show|give|make|create|draw) (?:me )?(?:a |an )?(?:visuals?|diagram|visual explanation)[.!?]*$""")
    private const val askPie = "Which parts make up the whole? Send the labels and amounts, for example Food 60%, Travel 40%."
    private const val askBar = "Which values should I compare? Send labels and amounts, for example Monday 12, Tuesday 18."

    fun direct(question: String, previous: RagTurn?): String? {
        val request = AuVisualProtocol.stripCall(question)
        val pending = when {
            previous?.answer?.endsWith(askPie) == true -> "pie"
            previous?.answer == askBar -> "bar"
            else -> null
        }
        val call = AuVisualProtocol.selectedCall(question)
        val explicit = AuTeachingPolicy.plan(question).visual
        if (explicit == AuTeachingPolicy.Visual.TEXT_ONLY) return null
        val kind = when {
            explicit == AuTeachingPolicy.Visual.REQUESTED -> AuVisualPlan.kind(question)
            pending != null && call == null -> if (pending == "pie") AuVisualPlan.Kind.PIE else AuVisualPlan.Kind.BAR
            else -> return null
        }
        if (kind == AuVisualPlan.Kind.AUTO && generic.matches(request) && previous != null &&
            AuVisualPlan.select(previous.question + "\nCurrent request: " + question).template == null &&
            AuVisualPlan.select(previous.question + "\nCurrent request: " + question).simulation == null) {
            return topicMap(previous.answer)
        }
        if (kind != AuVisualPlan.Kind.PIE && kind != AuVisualPlan.Kind.BAR) return null
        val input = request.replaceFirst(chartPrefix, "").trim()
        val bare = input.isEmpty() || input.equals("show me", true)
        val data = if (bare) AuVisualProtocol.stripCall(previous?.question.orEmpty()) else input
        val pie = kind == AuVisualPlan.Kind.PIE
        val ask = if (pie) askPie else askBar
        val parts = data.split(',', ';', '\n')
        val rows = parts.mapNotNull { pair.matchEntire(it.trim()) }
        if (rows.size != parts.size || rows.size !in 2..8) {
            // Leave requests about a named source to normal document retrieval.
            if (!bare && pending == null && !input.contains(Regex("""\d"""))) return null
            if (!bare && rows.isEmpty()) return null
            if (bare && previous != null && previous.answer.contains(Regex("""\d(?:\.\d+)?%"""))) {
                val prior = previous.answer.trim().split(',', ';', '\n')
                if (prior.size in 2..8 && prior.all { pair.matches(it.trim()) && it.trim().endsWith('%') })
                    return direct(previous.answer + " @call:" + kind.name.lowercase(), null)
                return null
            }
            return ask
        }
        val percentages = rows.count { it.groupValues[3].isNotEmpty() }
        if (percentages != 0 && percentages != rows.size) return ask
        if (pie && percentages > 0 && kotlin.math.abs(rows.sumOf { it.groupValues[2].toDouble() } - 100.0) > .00001)
            return "The percentages need to add up to 100%. $ask"
        val tag = kind.name
        val title = (if (pie) "Breakdown" else "Comparison") + if (percentages > 0) " (%)" else ""
        val block = "[$tag] $title\n" + rows.joinToString("\n") {
            it.groupValues[1].trim() + " | " + it.groupValues[2]
        } + "\n[/$tag]"
        return if (AuVisualController.validates(AuVisualPlan.Selection(kind), block)) block else ask
    }

    fun topicMap(answer: String): String? {
        if (answer.contains("\u0060\u0060\u0060")) return null
        val topics = heading.findAll(answer).map {
            it.groupValues[1].ifBlank { it.groupValues[2] }.trim().trimEnd(':')
        }.filter { it.length in 2..36 && it.none { c -> c in "[]<>|" } }
            .distinct().take(6).toList()
        if (topics.size < 2) return null
        val block = buildString {
            appendLine("[MAP] Topics in this explanation")
            appendLine("NODE | root | Overview")
            topics.forEachIndexed { i, title -> appendLine("NODE | n$i | $title") }
            topics.indices.forEach { appendLine("EDGE | root | n$it | includes") }
            append("[/MAP]")
        }
        return block.takeIf { AuVisualController.validates(AuVisualPlan.Selection(AuVisualPlan.Kind.MAP), it) }
    }
}
