package au.datacube.app.ui.documents

import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ExamPaper(val name: String, val text: String)
internal enum class ForecastBand(val label: String, val minimum: Int) {
    HIGH("High", 70), MEDIUM("Medium", 40), LOW("Low", 0);

    companion object {
        fun forPercent(percent: Int) = values().first { percent >= it.minimum }
    }
}

private const val PAPER_POINTS = 15
private const val MAX_PASSAGES = 6
private const val PASSAGE_POINTS = 2
private const val HEADING_POINTS = 5
private const val RELATIONSHIP_POINTS = 3

internal data class ExamTopic(
    val name: String, val evidence: String, val page: Int?, val meaning: String?,
    val kind: String, val occurrences: Int, val papers: List<String>, val heading: Boolean
) {
    val weight get() = papers.size * PAPER_POINTS + minOf(occurrences, MAX_PASSAGES) * PASSAGE_POINTS +
        (if (heading) HEADING_POINTS else 0) + (if (kind == "Relationship") RELATIONSHIP_POINTS else 1)

    // Use the same maximum for every topic, including on later pages.
    fun evidencePercent(paperCount: Int): Int {
        val maximum = paperCount.coerceAtLeast(0) * PAPER_POINTS +
            MAX_PASSAGES * PASSAGE_POINTS + HEADING_POINTS + RELATIONSHIP_POINTS
        return (weight.coerceIn(0, maximum) * 100 + maximum / 2) / maximum
    }

    val angle get() = when (kind) {
        "Relationship" -> "Explain the relationship involving $name and how a change affects the result."
        "Equation" -> "Apply $name to unfamiliar values and check the units."
        "Principle" -> "Explain $name and justify the main conclusion."
        else -> "Define $name and distinguish it from a related concept."
    }
}

/** Scores count independent evidence, never the probability of a particular exam question. */
internal object ExamMaterial {
    private val pageMarker = Regex("""^----- Page (\d+) -----$""")
    private val space = Regex("""\s+""")
    private val sentence = Regex("""(?<=[.!?])\s+""")
    private val words = Regex("""[\p{L}\d]+""")
    private val example = Regex("""(?i)\b(?:for example|for instance|worked example|example\s*\d*|illustration|suppose|imagine|consider a|let us|such as|following pages?|see (?:figure|table|page)|shown in|table of contents|all rights reserved|page \d+ of|exercise \d+|sample problem|solution\s*:|the reader|this chapter|we (?:have|can|will)|marks? awarded)\b|_{2,}|[?]""")
    private val story = Regex("""(?i)\b(?:boy|girl|student|teacher|friend|named|buys|bought|sold|visits|walks|travels|drives|earns|concert|saturday|yesterday|tomorrow|he|she|his|her|my|your)\b|[₦$€£]\s*\d""")
    private val weak = Regex("""(?i)^(?:a|an|these|those|it|this|that|they|there|we|you|i|what|which|when|where|some|such|each|one|other|here|all|any|if|as|in|on|chapter|page|figure|table|question|answer|solution|introduction|summary|notes|example|exercise|problem|using|given|let|note|result|following|our|students?|section|subject|term|case|thus|hence|then|however|and|but|for|from|because|therefore)\b""")
    private val statement = Regex("""(?i)^([\p{L}][\p{L}’'-]*(?: [\p{L}][\p{L}’'-]*){0,5}?) (is defined as|refers to|means|is|are|depends? on|increases?|decreases?|causes?|results? in|occurs? when|states? that|requires?|measures?|describes?|represents?|relates?|equals?|converts?|changes?|reduces?|attracts?|determines?|varies? with|is proportional to|is inversely proportional to) (.{10,})$""")
    private val headingLine = Regex("""(?i)^(?:#{1,4}\s+|(?:unit|chapter|section)\s+[\d.]+[ :.-]+|\d+(?:\.\d+)+\s+)(.{3,72})$""")
    private val formula = Regex("""(?i)^(force|momentum|speed|density|pressure|work|power|velocity|acceleration|kinetic energy|potential energy|resistance|voltage)\s*=\s*(.{3,80})$""")
    private val symbols = mapOf("F=ma" to "Force", "p=mv" to "Momentum", "V=IR" to "Voltage",
        "P=VI" to "Power", "W=Fd" to "Work", "P=F/A" to "Pressure", "ρ=m/V" to "Density")
    fun equationName(text: String) = symbols[text.trimEnd('.', '!').replace(space, "")
        .replace("×", "").replace("·", "").replace("*", "")]
    private fun key(text: String) = words.findAll(text.lowercase()).joinToString(" ") { it.value }
    private fun label(raw: String): String? {
        val name = raw.trim().removePrefix("The ").removePrefix("the ").trim().trimEnd(':')
        return name.takeIf { it.length in 3..64 && !weak.containsMatchIn(it) &&
            !story.containsMatchIn(it) && !example.containsMatchIn(it) && it.count(Char::isLetter) >= 3 }
    }

    fun eligible(text: String) = text.length in 18..450 && !example.containsMatchIn(text) &&
        !story.containsMatchIn(text) && text.count(Char::isDigit) <= 12

    private val number = Regex("""\d+(?:[.,]\d+)*%?""")
    private val shallow = Regex("""(?i)\b(?:fill in|blank|missing word|which word|complete the sentence|example above|name of the boy|who is)\b|_{2,}""")

    fun supported(q: GeneratedPracticeQuestion): Boolean {
        if (shallow.containsMatchIn(q.prompt) || q.prompt.length < 18 || q.modelAnswer.isBlank()) return false
        if (story.containsMatchIn(q.prompt) || example.containsMatchIn(q.prompt.trimEnd('?'))) return false
        val facts = number.findAll(q.reference).map { it.value }.toSet()
        if (number.findAll(q.prompt + " " + q.modelAnswer).any { it.value !in facts }) return false
        val evidence = key(q.reference).split(' ').toSet()
        val answer = key(q.modelAnswer).split(' ').filter { it.length >= 4 }.distinct()
        return answer.isNotEmpty() && answer.count { it in evidence } * 2 >= answer.size &&
            key(q.prompt).split(' ').any { it.length >= 4 && it in evidence }
    }

    private fun extract(text: String, page: Int?): ExamTopic? {
        equationName(text)?.let { return ExamTopic(it, text, page, null, "Equation", 1, emptyList(), false) }
        if (!eligible(text)) return null
        val raw = text.trimEnd('.', '!')
        val eq = formula.matchEntire(raw)
        if (eq != null && eq.groupValues[2].none(Char::isDigit))
            return ExamTopic(eq.groupValues[1], text, page, null, "Equation", 1, emptyList(), false)
        val match = statement.matchEntire(raw) ?: return null
        val name = label(match.groupValues[1].replace(Regex("(?i)^an? "), "")) ?: return null
        val verb = match.groupValues[2].lowercase()
        val desc = match.groupValues[3]
        val definition = verb in setOf("is defined as", "refers to", "means", "is", "are") &&
            !desc.startsWith("proportional ",true) && !desc.startsWith("inversely ",true)
        if (definition && desc.split(' ').size < 3) return null
        return ExamTopic(name, text, page, if (definition) desc else null,
            if (definition) "Definition" else "Relationship", 1, emptyList(), false)
    }

    private class Index {
        val topics = linkedMapOf<String, ExamTopic>()
        val headings = hashSetOf<String>()
        private val unique = hashSetOf<String>()
        fun add(topic: ExamTopic) {
            val id = key(topic.name)
            if (id.isBlank() || topics.size >= 4096 && id !in topics) return
            val old = topics[id]
            if (old != null && old.occurrences >= 6) return
            if (!unique.add(id + "|" + key(topic.evidence))) return
            val best = if (old == null || old.kind == "Principle" || topic.kind == "Equation" ||
                topic.meaning != null && old.meaning == null && old.kind != "Equation") topic else old
            topics[id] = best.copy(occurrences = (old?.occurrences ?: 0) + 1)
        }
        fun line(value: String, page: Int?, heading: String? = null) {
            val text = value.trim().replace(space, " ")
            for (part in text.splitToSequence(sentence)) {
                val t = extract(part, page)
                if (t != null) add(t)
                if (heading != null && eligible(part) && part.length >= 42 &&
                    !weak.containsMatchIn(part) && part != t?.evidence)
                    add(ExamTopic(heading, part, page, null, "Principle", 1, emptyList(), true))
            }
        }
        suspend fun ranked(papers: List<ExamPaper>): List<ExamTopic> {
            val hits = mutableMapOf<String, MutableList<String>>()
            val byLast = topics.keys.groupBy { it.substringAfterLast(' ') }
                .mapValues { (_, names) -> names.map { it.count { c -> c == ' ' } + 1 }.distinct() }
            val longest = byLast.values.maxOfOrNull { it.maxOrNull() ?: 1 } ?: 1
            val context = currentCoroutineContext()
            for (paper in papers.distinctBy { it.text }) {
                context.ensureActive()
                if (topics.isEmpty()) break
                // Only the longest possible topic needs to stay in the sliding window.
                val window = ArrayDeque<String>(longest)
                val matcher = words.toPattern().matcher(paper.text.lowercase())
                val found = hashSetOf<String>()
                var count = 0
                while (matcher.find()) {
                    if (count++ % 512 == 0) context.ensureActive()
                    if (window.size == longest) window.removeFirst()
                    val token = matcher.group()
                    window.addLast(token)
                    for (n in byLast[token].orEmpty()) {
                        if (n > window.size) continue
                        val phrase = if (n == 1) token else
                            window.subList(window.size - n, window.size).joinToString(" ")
                        if (phrase in topics && found.add(phrase)) hits.getOrPut(phrase) { mutableListOf() }.add(paper.name)
                    }
                    if (found.size == topics.size) break
                }
            }
            return topics.map { (id,item) ->
                item.copy(heading = item.heading || id in headings, papers = hits[id].orEmpty())
            }.sortedByDescending { it.weight }
        }
    }

    fun passages(evidence: List<SourceSnippet>) = Index().apply {
        evidence.forEach { line(it.text, it.page) }
    }.topics.values.toList()

    suspend fun scan(file: File, preview: String, papers: List<ExamPaper> = emptyList()): List<ExamTopic> {
        val index = Index()
        val context = currentCoroutineContext()
        val reader = if (file.isFile && file.length() > 0) file.bufferedReader() else preview.reader().buffered()
        var page: Int? = null
        var heading: String? = null
        var pending = ""
        fun flush() {
            if (pending.isNotBlank()) index.line(pending, page, heading)
            pending = ""
        }
        reader.useLines { lines ->
            for (raw in lines) {
                context.ensureActive()
                val line = raw.trim()
                val marker = pageMarker.matchEntire(line)
                if (marker != null) {
                    flush()
                    page = marker.groupValues[1].toIntOrNull()
                    heading = null
                    continue
                }
                val header = headingLine.matchEntire(line)
                if (header != null) {
                    flush()
                    heading = label(header.groupValues[1])
                    heading?.let { index.headings.add(key(it)) }
                    continue
                }
                if (line.isBlank()) { flush(); continue }
                val equation = formula.matches(line) || equationName(line) != null
                if (line.length + pending.length > 450 || equation) flush()
                pending = if (pending.isBlank()) line else "$pending $line"
                if (line.last() in ".!?" || pending.length >= 400 || equation) flush()
            }
            flush()
        }
        return index.ranked(papers)
    }
}
