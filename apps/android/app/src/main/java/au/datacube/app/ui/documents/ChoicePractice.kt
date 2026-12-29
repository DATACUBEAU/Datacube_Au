package au.datacube.app.ui.documents

import kotlin.random.Random
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The key and three alternatives come from the same document. Grade only exact choices. */
internal object ChoicePractice {
    private val filler = Regex("""(?i)\b(?:following pages?|next pages?|see (?:figure|table|page)|shown in (?:figure|table)|table of contents|turn (?:to|over)|all rights reserved|previous page|page \d+ of)\b""")
    private val definition = Regex("""^([\p{L}][\p{L}-]*(?: [\p{L}][\p{L}-]*){0,3}) (is defined as|refers to|means|is|are) (.{16,})[.!]$""")
    private val excluded = setOf("these","this","those","that","there","which","they","such","what","here","when","also","where","each","some","other")
    private data class Item(val sentence: String, val page: Int?, val subject: String?, val meaning: String?)

    fun build(evidence: List<SourceSnippet>, count: Int, focus: String,
              random: Random = Random.Default): List<GeneratedPracticeQuestion> {
        if (count <= 0) return emptyList()
        val items = evidence.asSequence().flatMap { source ->
            StudyFormat.sentences(source.text.take(5000)).asSequence().mapNotNull { sentence ->
                if ("____" in sentence || filler.containsMatchIn(sentence)) return@mapNotNull null
                val match = definition.matchEntire(sentence)
                val subject = match?.groupValues?.get(1)?.takeIf {
                    it.length <= 40 && it.substringBefore(' ').lowercase() !in excluded
                }
                Item(sentence, source.page, subject, match?.groupValues?.get(3))
            }
        }.distinctBy { it.sentence.lowercase() }.toList()
        val terms = items.flatMap { StudyFormat.terms(it.sentence, 24) }
            .filter { it.length in 4..32 }.distinctBy { it.lowercase() }
        val subjects = items.mapNotNull { it.subject }.distinctBy { it.lowercase() }
        val focusTerms = if (focus == "All topics") emptyList() else StudyFormat.terms(focus, 8)
        val used = mutableSetOf<String>()
        val result = mutableListOf<GeneratedPracticeQuestion>()
        for (item in items.shuffled(random).sortedByDescending { it.subject != null }) {
            if (focus != "All topics" && !item.sentence.contains(focus,true) &&
                focusTerms.none { item.sentence.contains(it,true) }) continue
            val conceptual = item.subject != null && subjects.size >= 4 &&
                item.meaning?.contains(item.subject, ignoreCase=true) == false
            val answer = if (conceptual) requireNotNull(item.subject) else StudyFormat.gap(item.sentence)
            if (answer.isBlank() || answer.lowercase() in used) continue
            val prompt = if (conceptual) "Which term matches this description?\n" + item.meaning
                else StudyFormat.blankTerm(item.sentence,answer)
            if (!conceptual && !prompt.contains("____")) continue
            val alternatives = (if (conceptual) subjects else terms)
                .filterNot { it.equals(answer,true) || item.sentence.contains(it,true) ||
                    answer.contains(it,true) || it.contains(answer,true) }
                .shuffled(random)
                .sortedBy { kotlin.math.abs(it.length-answer.length) +
                    (if (it.endsWith("s")==answer.endsWith("s")) 0 else 6) }
                .take(3)
            if (alternatives.size != 3) continue
            used.add(answer.lowercase())
            result += GeneratedPracticeQuestion(prompt,answer,item.sentence,item.page,
                if (conceptual) "Key concept" else "Complete the sentence",
                (alternatives + answer).shuffled(random))
            if (result.size >= count) break
        }
        return result
    }

    // Read the extraction sequentially. Distractors come from nearby material.
    suspend fun bank(file: File, preview: String, focus: String, style: String = "Multiple choice"): List<GeneratedPracticeQuestion> {
        val result = mutableListOf<GeneratedPracticeQuestion>()
        val seen = hashSetOf<String>()
        val answers = hashSetOf<String>()
        val batch = mutableListOf<SourceSnippet>()
        val marker = Regex("""^----- Page (\d+) -----$""")
        var page: Int? = null
        val context = currentCoroutineContext()
        fun drain() {
            val candidates = if (style == "Multiple choice") build(batch, Int.MAX_VALUE, focus)
                else GeneratedPracticeParser.fromPassages(batch, Int.MAX_VALUE, focus, style)
            for (q in candidates) {
                if (filler.containsMatchIn(q.reference)) continue
                val prompt = q.prompt.lowercase()
                val answer = q.modelAnswer.lowercase()
                if (prompt !in seen && answer !in answers) {
                    result.add(q)
                    seen.add(prompt)
                    answers.add(answer)
                }
            }
            batch.clear()
        }
        val reader = if (file.isFile && file.length() > 0) file.bufferedReader() else preview.reader().buffered()
        reader.useLines { lines ->
            val block = StringBuilder()
            fun flush() {
                if (block.isNotEmpty()) {
                    batch.add(SourceSnippet(block.toString(), page))
                    block.clear()
                }
            }
            for (line in lines) {
                context.ensureActive()
                val header = marker.matchEntire(line.trim())
                if (header != null) {
                    flush()
                    page = header.groupValues[1].toIntOrNull()
                    continue
                }
                for (piece in line.splitToSequence(Regex("""(?<=[.!?])\s+"""))) {
                    if (block.length + piece.length > 4000) flush()
                    if (piece.length <= 4000) block.append(piece).append(' ')
                    if (block.length >= 1200 && piece.lastOrNull() in listOf('.', '!', '?')) flush()
                    if (batch.size >= 20) {
                        val overlap = batch.takeLast(5)
                        drain()
                        batch.addAll(overlap)
                    }
                }
            }
            flush()
            drain()
        }
        return result
    }

    // Spread the high-priority subset across the book. Prefer definitions and recurring concepts.
    fun select(bank: List<GeneratedPracticeQuestion>, mode: String, count: Int): List<GeneratedPracticeQuestion> {
        if (bank.isEmpty() || mode == "All questions") return bank
        val frequency = bank.flatMap { StudyFormat.terms(it.reference, 16).map(String::lowercase) }
            .groupingBy { it }.eachCount()
        val ranked = bank.chunked(24).map { section ->
            section.sortedByDescending { q ->
                (if (q.topic == "Key concept") 100 else 0) + (frequency[q.modelAnswer.lowercase()] ?: 0).coerceAtMost(99)
            }
        }
        val ordered = (0 until 24).flatMap { i -> ranked.mapNotNull { it.getOrNull(i) } }
        val size = if (mode == "Custom count") count else
            (kotlin.math.sqrt(bank.size.toDouble()) * 2).toInt().coerceAtLeast((bank.size + 2) / 3)
        return ordered.take(size.coerceIn(0, bank.size))
    }

    data class Score(val correct: Int, val skipped: Int, val total: Int) {
        val incorrect get() = total - correct - skipped
        val percent get() = if (total == 0) 0 else (correct * 100 + total/2) / total
    }

    fun score(questions: List<GeneratedPracticeQuestion>, answers: Map<Int,String>): Score {
        require(questions.all { it.options.size == 4 && it.modelAnswer in it.options })
        return Score(questions.indices.count { answers[it] == questions[it].modelAnswer },
            questions.indices.count { answers[it].isNullOrBlank() }, questions.size)
    }

    fun retry(questions: List<GeneratedPracticeQuestion>, answers: Map<Int,String>) =
        questions.filterIndexed { index,q -> q.options.isNotEmpty() && answers[index] != q.modelAnswer }
            .map { it.copy(options=it.options.shuffled()) }
}
