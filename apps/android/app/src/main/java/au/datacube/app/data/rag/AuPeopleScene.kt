package au.datacube.app.data.rag

/** Neutral instructional silhouettes; the renderer owns all body geometry. */
internal enum class AuFigurePose { STAND, WALK, POINT, RAISE_HAND, SIT, PUSH }
internal data class AuFigure(val pose: AuFigurePose, val label: String, val explanation: String)
internal data class AuPeopleScene(val title: String, val figures: List<AuFigure>)

internal object AuPeopleParser {
    private fun safe(s: String, max: Int) = s.length in 1..max &&
        s.none { it.isISOControl() || it in "[]<>|" }
    fun parse(title: String, rows: List<String>): AuPeopleScene? {
        if (!safe(title,100) || rows.size !in 1..4) return null
        val figures = rows.map { row ->
            val parts = row.split('|').map(String::trim)
            if (parts.size != 4 || parts[0] != "PERSON" ||
                !safe(parts[2],50) || !safe(parts[3],180)) return null
            val pose = AuFigurePose.entries.firstOrNull { it.name == parts[1] } ?: return null
            AuFigure(pose,parts[2],parts[3])
        }
        return AuPeopleScene(title,figures)
    }
}
