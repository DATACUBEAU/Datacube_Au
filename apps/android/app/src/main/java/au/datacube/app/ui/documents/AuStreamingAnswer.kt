package au.datacube.app.ui.documents

import android.os.SystemClock
import au.datacube.app.data.rag.ModelOutputCleaner

/** One request's visible stream. Parsing/cleaning runs on the inference thread,
 * only changed snapshots cross to the main dispatcher. Always flush final text. */
internal class AuStreamingAnswer(
    private val sourceCount: Int,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val publish: suspend (String) -> Unit
) {
    private val raw = StringBuilder()
    private var lastUpdate: Long? = null
    private var lastVisible = ""
    suspend fun append(part: String) {
        if (part.isEmpty()) return
        // Keep existing bounded history contract; report overflow rather than
        // passing off a silently truncated reply as a successful answer.
        check(raw.length + part.length <= 64_000) { "Response exceeds the local output safety limit." }
        raw.append(part)
        val now = clock()
        val previous = lastUpdate
        // While the answer is still hidden, check more frequently for the first visible text.
        // Never throttle discovery of the first actual visible answer. Once text
        // is displayed, publish completed paragraphs promptly and coalesce other chunks.
        val interval = 80L
        if (lastVisible.isNotBlank() && previous != null && now - previous < interval && !part.contains('\n')) return
        emit(ModelOutputCleaner.streamingVisible(raw.toString(), sourceCount))
        lastUpdate = now
    }

    suspend fun finish(): String {
        val answer = ModelOutputCleaner.streamingVisible(raw.toString(), sourceCount, final = true).trim()
        check(answer.isNotBlank()) { "AU produced no visible answer. Try again." }
        emit(answer)
        return answer
    }

    fun partial(): String = runCatching { ModelOutputCleaner.streamingVisible(raw.toString(), sourceCount).trim() }
        .getOrDefault(lastVisible.trim())

    private suspend fun emit(answer: String) {
        if (answer == lastVisible) return
        lastVisible = answer
        publish(answer)
    }
}
