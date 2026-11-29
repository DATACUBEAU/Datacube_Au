package au.datacube.app.data.rag

internal object AuTextbookBoundaries {
    private val heading = Regex("""^(?:chapter|unit|section|lesson|part|appendix)\s+(?:[\p{L}\p{N}]+)(?:[.:\s].*)?$|^#{1,4}\s+.+$|^\d+(?:\.\d+){1,4}\s+[^.!?]{2,100}$""", RegexOption.IGNORE_CASE)
    fun isHeading(line: String): Boolean = line.length in 3..120 && heading.matches(line.trim())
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
