package au.datacube.app.ui.documents

import android.os.SystemClock
import au.datacube.app.data.rag.ModelOutputCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    private var plainOnly = true

    // A conservative fast path: ordinary letters and prose punctuation cannot
    // introduce hidden thought tags, citations, list markers or native blocks.
    // Once any structural character arrives, use the full cleaner for this request.
    private fun snapshot(): String {
        if (!plainOnly) return ModelOutputCleaner.streamingVisible(raw.toString(), sourceCount)
        check(raw.length <= 12_000) { "Response exceeds the saved-answer limit. Ask for a shorter response." }
        return raw.toString()
    }
    suspend fun append(part: String) {
        if (part.isEmpty()) return
        // Keep existing bounded history contract; report overflow rather than
        // passing off a silently truncated reply as a successful answer.
        check(raw.length + part.length <= 64_000) { "Response exceeds the local output safety limit." }
        plainOnly = plainOnly && part.all { it.isLetter() || it in " .,!?:;\n\t" }
        raw.append(part)
        val now = clock()
        val previous = lastUpdate
        // While the answer is still hidden, check more frequently for the first visible text.
        // Never throttle discovery of the first actual visible answer. Once text
        // is displayed, publish completed paragraphs promptly and coalesce other chunks.
        val interval = 150L
        if (lastVisible.isNotBlank() && previous != null && now - previous < interval) return
        emit(snapshot())
        lastUpdate = now
    }

    suspend fun finish(): String {
        val finalRaw = raw.toString()
        val answer = withContext(Dispatchers.Default) {
            au.datacube.app.ui.common.AuVisualController.finishStream(finalRaw, sourceCount)
        }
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
