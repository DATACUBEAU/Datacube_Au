package au.datacube.app.ui.documents

import kotlin.random.Random
import java.io.File

/** The key and three alternatives come from the same document. Grade only exact choices. */
internal object ChoicePractice {
    fun build(evidence: List<SourceSnippet>, count: Int, focus: String,
              random: Random = Random.Default): List<GeneratedPracticeQuestion> =
        assemble(ExamMaterial.passages(evidence), focus, "OBJ", random).take(count.coerceAtLeast(0))

    fun written(evidence: List<SourceSnippet>, count: Int, focus: String): List<GeneratedPracticeQuestion> {
        val groups = evidence.map { assemble(ExamMaterial.passages(listOf(it)), focus, "Theory", Random.Default) }
        return (0 until (groups.maxOfOrNull { it.size } ?: 0)).asSequence()
            .flatMap { index -> groups.asSequence().mapNotNull { it.getOrNull(index) } }
            .distinctBy { it.prompt.lowercase() }.take(count.coerceAtLeast(0)).toList()
    }

    private fun calculation(item: ExamTopic, objective: Boolean, random: Random): GeneratedPracticeQuestion? {
        val line = item.evidence.lowercase()
        val kind = item.name.lowercase()
        val symbol = ExamMaterial.equationName(item.evidence)
        if (symbol == null && !listOf("product", "multiplied by", "times", "×", "*", " x ").any { it in line }) return null
        val mass = random.nextInt(3, 13)
        val rate = random.nextInt(2, 9)
        val task: String
        val unit: String
        val rule: String
        when {
            symbol == "Force" || kind == "force" && "mass" in line && "acceleration" in line -> {
                task = "A ${mass} kg trolley accelerates at ${rate} m/s². Determine the net force acting on it."
                unit = "N"
                rule = "F = ma"
            }
            symbol == "Momentum" || kind == "momentum" && "mass" in line && "velocity" in line -> {
                task = "A ${mass} kg cart moves east at ${rate} m/s. Determine its momentum."
                unit = "kg·m/s east"
                rule = "p = mv"
            }
            symbol == "Voltage" -> {
                task = "A resistor of $mass Ω carries a current of $rate A. Calculate the potential difference across it."
                unit = "V"
                rule = "V = IR"
            }
            symbol == "Power" -> {
                task = "A device draws $rate A from a $mass V DC supply. Calculate its electrical power."
                unit = "W"
                rule = "P = VI"
            }
            symbol == "Work" -> {
                task = "A constant $mass N force moves a block $rate m in the direction of the force. Find the work done."
                unit = "J"
                rule = "W = Fd"
            }
            symbol == "Pressure" -> {
                task = "A force of ${mass * rate} N acts normally on an area of $rate m². Calculate the pressure."
                unit = "Pa"
                rule = "P = F/A"
            }
            symbol == "Density" -> {
                task = "A sample of mass ${mass * rate} g occupies $rate cm³. Calculate its density."
                unit = "g/cm³"
                rule = "ρ = m/V"
            }
            else -> return null
        }
        val divide = symbol == "Pressure" || symbol == "Density"
        val correct = if (divide) mass else mass * rate
        val working = if (divide) "${mass * rate} ÷ $rate" else "$mass × $rate"
        val options = if (objective) listOf(correct, mass + rate, correct + rate, correct - rate, correct + 1, correct + 2, correct + 3,
            correct * 2, correct + mass).filter { it > 0 }.distinct().take(4).map { "$it $unit" }.shuffled(random) else emptyList()
        return GeneratedPracticeQuestion(if (objective) task else "$task Show your formula and working.",
            if (objective) "$correct $unit" else "$rule = $working = $correct $unit",
            item.evidence, item.page, "Application", options)
    }

    private fun assemble(topics: List<ExamTopic>, focus: String, style: String, random: Random): List<GeneratedPracticeQuestion> {
        val definitions = topics.filter { it.meaning != null }.distinctBy { it.meaning?.lowercase() }
        val result = mutableListOf<GeneratedPracticeQuestion>()
        val focusTerms = if (focus == "All topics") emptyList() else StudyFormat.terms(focus, 8)
        val mixed = style == "Mixed"
        val written = style in listOf("Theory", "Explain", "Recall")
        for (item in topics) {
            if (focus != "All topics" && !item.evidence.contains(focus, true) &&
                focusTerms.none { item.evidence.contains(it, true) }) continue
            val objective = !written && (!mixed || result.size % 2 == 0)
            val calculation = calculation(item, objective, random)
            if (calculation != null) {
                result += calculation
                continue
            }
            if (objective && item.meaning != null && !item.meaning.contains(item.name, true)) {
                val start = random.nextInt(definitions.size)
                val other = definitions.indices.asSequence().map { definitions[(start + it) % definitions.size] }.filter {
                    !it.name.contains(item.name, true) && !item.evidence.contains(it.name, true) &&
                        !it.meaning.equals(item.meaning, true)
                }.take(24).toList().shuffled(random).take(3)
                if (other.size == 3) {
                    val choices = (other.map { it.name } + item.name).shuffled(random)
                    result += GeneratedPracticeQuestion("Which concept best describes the following?\n" +
                        item.meaning.replaceFirstChar { it.uppercase() } + ".", item.name,
                        item.evidence, item.page, "Key concept", choices)
                    continue
                }
            }
            if (!written && !mixed) continue
            val prompt = when (item.kind) {
                "Definition" -> "Define ${item.name} in your own words. Give an application and explain why it fits the definition."
                "Equation" -> "Write the equation for ${item.name}. Identify the quantities and explain how they are related."
                "Relationship" -> "Explain the relationship involving ${item.name}. Identify the relevant factors and justify the outcome."
                else -> "Explain the central principle of ${item.name} and support your reasoning with evidence from the text."
            }
            result += GeneratedPracticeQuestion(prompt, item.evidence, item.evidence, item.page, "Theory")
        }
        return result
    }

    suspend fun bank(file: File, preview: String, focus: String, style: String = "Multiple choice") =
        assemble(ExamMaterial.scan(file, preview), focus, style, Random.Default)

    // Spread the high-priority subset across the book. Prefer definitions and recurring concepts.
    fun select(bank: List<GeneratedPracticeQuestion>, mode: String, count: Int): List<GeneratedPracticeQuestion> {
        val ordered = selectRanked(bank, mode, count).toMutableList()
        if (ordered.size >= 2 && ordered.all { it.options.isEmpty() == ordered.first().options.isEmpty() }) {
            bank.firstOrNull { it.options.isEmpty() != ordered.first().options.isEmpty() }?.let { ordered[ordered.lastIndex] = it }
        }
        return ordered
    }

    private fun selectRanked(bank: List<GeneratedPracticeQuestion>, mode: String, count: Int): List<GeneratedPracticeQuestion> {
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
        val obj = questions.indices.filter { questions[it].options.isNotEmpty() }
        require(obj.all { questions[it].options.size == 4 && questions[it].modelAnswer in questions[it].options })
        return Score(obj.count { answers[it] == questions[it].modelAnswer },
            obj.count { answers[it].isNullOrBlank() }, obj.size)
    }

    fun retry(questions: List<GeneratedPracticeQuestion>, answers: Map<Int,String>) =
        questions.filterIndexed { index,q -> q.options.isNotEmpty() && answers[index] != q.modelAnswer }
            .map { it.copy(options=it.options.shuffled()) }
}
