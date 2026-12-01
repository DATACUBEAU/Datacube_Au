package au.datacube.app.data.rag

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import au.datacube.app.models.ActiveLocalChatModel

/** Explicit local diagnostic; no model downloads, document contents, uploads
 * or conversation-history writes. Uses the same generator as normal AU chat.
 * The initial run may already be warm; report that fact rather than forcing
 * a cold reload or claiming a synthetic benchmark measures real phones. */
internal object AuInferenceDiagnostics {
    data class Sample(val model: String, val warm: Boolean, val firstVisibleMs: Long,
        val totalMs: Long, val stages: List<String>, val firstNativeMs: Long?,
        val availableBeforeMiB: Long?, val availableAfterMiB: Long?)

    private fun availableMemoryMiB(context: Context): Long? {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
        val info = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        return info.availMem / (1024L * 1024L)
    }
    suspend fun run(context: Context, onSample: suspend (Sample) -> Unit) {
        val model = requireNotNull(ActiveLocalChatModel(context).selected()) {
            "Download and select a chat model first."
        }
        check(LocalGenerativeEngine.installed(context)) { "The selected model is not installed." }
        LocalComputeGate.interactiveRequest {
            repeat(2) {
                check(ActiveLocalChatModel(context).selected() == model) { "The active model changed." }
                val raw = StringBuilder()
                val stages = mutableListOf<String>()
                val before = availableMemoryMiB(context)
                val started = SystemClock.elapsedRealtime()
                var firstNative: Long? = null
                var firstVisible = -1L
                LocalGenerativeEngine.generate(context,
                    groundedPrompt = "What is two plus two? Answer briefly.",
                    generalOnly = true, effort = AuEffort.FAST,
                    question = "What is two plus two? Answer briefly.",
                    onStage = { stages.add(it) }) { part ->
                    if (firstNative == null && part.isNotEmpty()) firstNative = SystemClock.elapsedRealtime() - started
                    raw.append(part)
                    if (firstVisible < 0 && ModelOutputCleaner.streamingVisible(raw.toString(),0).isNotBlank())
                        firstVisible = SystemClock.elapsedRealtime() - started
                }
                val visible = ModelOutputCleaner.streamingVisible(raw.toString(),0,final = true)
                check(visible.isNotBlank()) { "The model returned no visible answer." }
                val elapsed = SystemClock.elapsedRealtime() - started
                val warm = stages.any { it == "Reused loaded chat model" }
                if (warm && firstVisible >= 0) au.datacube.app.models.ModelSpeedHistory(context).save(model, firstVisible, elapsed)
                onSample(Sample(model, warm,
                    if (firstVisible < 0) elapsed else firstVisible, elapsed, stages.toList(),
                    firstNative, before, availableMemoryMiB(context)))
            }
        }
    }
}
