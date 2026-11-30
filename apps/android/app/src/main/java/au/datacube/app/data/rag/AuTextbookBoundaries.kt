package au.datacube.app.data.rag

internal object AuTextbookBoundaries {
    private val heading = Regex("""^(?:chapter|unit|section|lesson|part|appendix)\s+(?:[\p{L}\p{N}]+)(?:[.:\s].*)?$|^#{1,4}\s+.+$|^\d+(?:\.\d+){1,4}\s+[^.!?]{2,100}$""", RegexOption.IGNORE_CASE)
    fun isHeading(line: String): Boolean = line.length in 3..120 && heading.matches(line.trim())
    class SectionPath {
        private val levels = sortedMapOf<Int, String>()
        fun accept(line: String) {
            if (!isHeading(line)) return
            val title = line.trim().take(120)
            val level = when {
                title.startsWith("#") -> title.takeWhile { it == '#' }.length
                Regex("""^(?:chapter|unit|part|appendix)\b""", RegexOption.IGNORE_CASE).containsMatchIn(title) -> 1
                title.first().isDigit() -> title.substringBefore(' ').count { it == '.' } + 1
                else -> 2
            }.coerceIn(1, 6)
            levels.keys.filter { it >= level }.toList().forEach { levels.remove(it) }
            levels[level] = title
        }
        fun value(): String = levels.values.joinToString(" > ").takeLast(320)
    }
    fun end(text: String, target: Int): Int {
        val limit = minOf(target, text.length)
        if (limit == text.length) return limit
        val floor = limit / 2
        val paragraph = text.lastIndexOf("\n\n", limit - 2)
        if (paragraph >= floor) return paragraph
        val sentence = (limit - 1 downTo floor).firstOrNull {
            text[it] in ".!?" && it + 1 < text.length && text[it + 1].isWhitespace()
        }
        if (sentence != null) return sentence + 1
        val whitespace = (limit - 1 downTo floor).firstOrNull { text[it].isWhitespace() }
        val chosen = whitespace ?: limit
        return if (chosen > 1 && text[chosen - 1].isHighSurrogate()) chosen - 1 else chosen
    }
}
