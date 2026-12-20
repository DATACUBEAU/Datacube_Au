package au.datacube.app.audio

/**
 * Transcript prepared from source-grounded excerpts. "Host" and "Guide" are
 * roles in a single AI-generated dialogue, not two independent reasoning models.
 */
enum class PodcastSpeaker { HOST, GUIDE }

data class PodcastTurn(val speaker: PodcastSpeaker, val text: String)

object PodcastDialogue {
    const val MAX_TURNS = 14
    private val linePattern = Regex(
        """^\s*(?:[*_-]+\s*)?(QUESTION|ANSWER|HOST|GUIDE|EXPERT|GUEST|SPEAKER\s*[12])\s*:\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

    fun parse(raw: String): List<PodcastTurn> {
        val result = mutableListOf<PodcastTurn>()
        for (line in raw.lineSequence()) {
            val clean = line.trim().trimStart('-', '*', ' ')
            val match = linePattern.find(clean)
            if (match != null) {
                val role = match.groupValues[1].uppercase().replace(Regex("""\s+"""), "")
                val speaker = if (role == "QUESTION" || role == "HOST" || role == "SPEAKER1") {
                    PodcastSpeaker.HOST
                } else PodcastSpeaker.GUIDE
                val text = sanitize(match.groupValues[2])
                if (text.isNotBlank()) {
                    if (result.lastOrNull()?.speaker == speaker) {
                        result[result.lastIndex] = PodcastTurn(speaker, sanitize(result.last().text + " " + text))
                    } else result += PodcastTurn(speaker, text)
                }
            } else if (result.isNotEmpty() && !clean.startsWith("#")) {
                // Some small local models wrap a long line. Preserve it as part
                // of the preceding speaker, never as an unattributed third voice.
                val continued = sanitize(result.last().text + " " + clean)
                result[result.lastIndex] = result.last().copy(text = continued)
            }
            require(result.size <= MAX_TURNS) { "Podcast has too many speaker turns. Regenerate a shorter dialogue." }
        }
        val useful = result.dropWhile { it.speaker != PodcastSpeaker.HOST }
            .dropLastWhile { it.speaker != PodcastSpeaker.GUIDE }
        require(isValid(useful)) {
            "AU did not produce a clear narrated story. Try generating again."
        }
        return useful
    }

    /** Apply the same dialogue contract to generated and persisted transcripts. */
    internal fun isValid(turns: List<PodcastTurn>): Boolean =
        turns.size in 4..MAX_TURNS && turns.size % 2 == 0 &&
            turns.withIndex().all { (index, turn) ->
                turn.speaker == if (index % 2 == 0) PodcastSpeaker.HOST else PodcastSpeaker.GUIDE
            } &&
            turns.all { it.text.length in 8..2_000 && it.text.isNotBlank() } &&
            turns.any { it.speaker == PodcastSpeaker.HOST && '?' in it.text }

    /** Invalid stored rows must reject the whole transcript, not splice speakers. */
    internal fun restore(turns: List<PodcastTurn?>): List<PodcastTurn> {
        if (turns.size !in 4..MAX_TURNS || turns.any { it == null }) return emptyList()
        val normalized = turns.filterNotNull().map { it.copy(text = sanitize(it.text)) }
        return if (isValid(normalized)) normalized else emptyList()
    }

    fun sanitize(text: String): String =
        text.replace(Regex("""(?s)<think>.*?</think>"""), "")
            .replace(Regex("""\[(?:\d{1,2})\]"""), "")
            .replace(Regex("""(?i)(?:https?://|www\.)[^\s<>]+"""), "link in the document")
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""^[\"'*\s]+|[\"'*\s]+$"""), "")
            .trim()

    fun voiceFor(speaker: PodcastSpeaker): String =
        if (speaker == PodcastSpeaker.HOST) "af_heart" else "am_adam"

    fun spokenPairs(turns: List<PodcastTurn>): List<Pair<String, String>> =
        turns.take(MAX_TURNS).map { voiceFor(it.speaker) to it.text }
}
