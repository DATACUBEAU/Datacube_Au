package au.datacube.app.data.rag

import android.app.ActivityManager
import android.content.Context

/** Device-private, bounded settings. Auto leaves the existing adaptive effort planner in control. */
internal enum class AuRetrievalMode { HYBRID, KEYWORD, VECTOR }

internal data class AuRuntimeSettings(
    val automatic: Boolean = true,
    val retrieval: AuRetrievalMode = AuRetrievalMode.HYBRID,
    val chunks: Int = 5,
    val temperature: Float = .35f,
    val topK: Int = 20,
    val outputCap: Int = 1536,
    val nativeTools: Boolean = false,
    val reviewAnswers: Boolean = true,
    val contextWindow: Int = 0
) {
    fun bounded() = copy(
        contextWindow = contextWindow.takeIf { it in setOf(4096, 8192) } ?: 0,
        chunks = chunks.coerceIn(1, 8),
        temperature = if (temperature.isFinite()) temperature.coerceIn(.05f, 1.2f) else .35f,
        topK = topK.coerceIn(1, 64),
        outputCap = outputCap.coerceIn(256, 3072)
    )

    /** Never truncate evidence or multimodal/study inputs merely to fit an experimental cap. */
    fun explicitContextWindow(prompt: String, effort: AuEffort, multimodal: Boolean, study: Boolean): Int? {
        val window = bounded().contextWindow
        if (automatic || window == 0 || multimodal || study) return null
        val reserved = 1800 + effort.outputTokens + effort.thinkingTokens
        return window.takeIf { AuContextBudget.estimate(prompt) + reserved <= it }
    }

    fun retrievalMode(): AuRetrievalMode = if (automatic) AuRetrievalMode.HYBRID else retrieval

    fun retrievalLimit(effort: AuEffort, criticallyConstrained: Boolean): Int =
        if (automatic) effort.sourceLimit
        else if (criticallyConstrained) minOf(chunks, 3) else chunks

    fun outputLimit(planned: Int?, ceiling: Int, criticallyConstrained: Boolean): Int? =
        if (automatic || planned == null) planned
        else minOf(outputCap, if (criticallyConstrained) minOf(ceiling, 768) else 3072)
            .let { minOf(it, planned) }
}

internal class AuRuntimePreferences(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("au_runtime_settings", Context.MODE_PRIVATE)
    fun read(): AuRuntimeSettings = AuRuntimeSettings(
        automatic = prefs.getBoolean("automatic", true),
        retrieval = runCatching { AuRetrievalMode.valueOf(prefs.getString("retrieval", "HYBRID") ?: "HYBRID") }
            .getOrDefault(AuRetrievalMode.HYBRID),
        chunks = prefs.getInt("chunks", 5),
        temperature = prefs.getFloat("temperature", .35f),
        topK = prefs.getInt("top_k", 20),
        outputCap = prefs.getInt("output_cap", 1536),
        nativeTools = prefs.getBoolean("native_tools", false),
        reviewAnswers = prefs.getBoolean("review_answers", true),
        contextWindow = prefs.getInt("context_window", 0)
    ).bounded()

    fun save(value: AuRuntimeSettings) {
        val s = value.bounded()
        prefs.edit().putBoolean("automatic", s.automatic)
            .putString("retrieval", s.retrieval.name).putInt("chunks", s.chunks)
            .putFloat("temperature", s.temperature).putInt("top_k", s.topK)
            .putInt("output_cap", s.outputCap).putBoolean("native_tools", s.nativeTools)
            .putBoolean("review_answers", s.reviewAnswers).putInt("context_window", s.contextWindow).apply()
    }
    fun reset() = prefs.edit().clear().apply()

    fun recommended(): AuEffort = AuEffort.MAXIMUM.forDevice(app)
    fun initialEffort(): AuEffort = AuEffort.entries[minOf(AuEffort.BALANCED.ordinal, recommended().ordinal)]
    fun constrained(): Boolean {
        val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        val m = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        return manager.isLowRamDevice || m.lowMemory || m.availMem < 1024L * 1024 * 1024
    }
    fun retrievalLimit(effort: AuEffort): Int = read().retrievalLimit(effort, constrained())
    fun retrievalMode(): AuRetrievalMode = read().retrievalMode()
}
