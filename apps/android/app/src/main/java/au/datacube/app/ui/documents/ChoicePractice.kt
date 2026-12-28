package au.datacube.app.ui.documents

import kotlin.random.Random

/** The key and three alternatives come from the same document. Grade only exact choices. */
internal object ChoicePractice {
    private val definition = Regex("""^([\p{L}][\p{L}-]*(?: [\p{L}][\p{L}-]*){0,3}) (is defined as|refers to|means|is|are) (.{16,})[.!]$""")
    private val excluded = setOf("these","this","those","that","there","which","they","such","what","here","when","also","where","each","some","other")
    private data class Item(val sentence: String, val page: Int?, val subject: String?, val meaning: String?)

    fun build(evidence: List<SourceSnippet>, count: Int, focus: String,
              random: Random = Random.Default): List<GeneratedPracticeQuestion> {
        val items = evidence.asSequence().take(150).flatMap { source ->
            StudyFormat.sentences(source.text.take(5000)).asSequence().mapNotNull { sentence ->
                if ("____" in sentence) return@mapNotNull null
                val match = definition.matchEntire(sentence)
                val subject = match?.groupValues?.get(1)?.takeIf {
                    it.length <= 40 && it.substringBefore(' ').lowercase() !in excluded
                }
                Item(sentence, source.page, subject, match?.groupValues?.get(3))
            }
        }.distinctBy { it.sentence.lowercase() }.take(240).toList()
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
            if (result.size >= count.coerceIn(1,15)) break
        }
        return result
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
