package au.datacube.app.monetization

/** Volatile, fixed stage codes only. Shared only when the user copies diagnostics. */
internal object DeliveryTrace {
    private val recent = ArrayDeque<String>()
    @Synchronized fun add(stage: AdStage, placement: NativeAdPlacement? = null, code: Int? = null) {
        val line = (placement?.let { it.name + "/" } ?: "") + stage.name +
            (code?.takeIf { it in 100..599 }?.let { "/$it" } ?: "")
        if (recent.lastOrNull() == line) return
        if (recent.size >= 32) recent.removeFirst()
        recent.addLast(line)
    }
    @Synchronized fun snapshot(): String = recent.joinToString(" > ").ifEmpty { "No events" }
    @Synchronized fun clear() = recent.clear()
}
