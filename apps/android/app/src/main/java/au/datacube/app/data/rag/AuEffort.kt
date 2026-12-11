package au.datacube.app.data.rag

import android.content.Context

/** Bounded native thinking budgets for Gemma 4; other models use context and output policy. */
enum class AuEffort(
    val label: String, val description: String, val sourceLimit: Int,
    val historyLimit: Int, val thinkingTokens: Int, val outputTokens: Int, val instruction: String
) {
    FAST("Fast", "Quick direct answers", 3, 2, 0, 768, "Give a concise direct answer with essential explanation."),
    BALANCED("Balanced", "Adaptive depth", 5, 3, 256, 1536, "Match the explanation depth to the actual question."),
    DEEP("Deep", "More evidence and reasoning", 6, 4, 768, 2304, "Explain difficult concepts carefully with relevant examples, explicit assumptions and a short verification of the conclusion. State uncertainty."),
    MAXIMUM("Maximum", "Highest bounded local effort", 8, 5, 1536, 3072, "Check the question, evidence and conclusion carefully. Explain important relationships, limitations and relevant examples. State uncertainty. Never reveal private reasoning.");

    /** Memory heuristics never silently override the user's selected effort.
     * Genuine allocation failures remain handled by LocalComputeGate. */
    fun forMemory(totalBytes: Long, availableBytes: Long, lowRam: Boolean): AuEffort = this

    fun forDevice(context: Context): AuEffort = this

    fun thinkingBudget(modelId: String, lowRam: Boolean): Int? =
        when (modelId) {
            "qwen3-1.7b" -> 0
            "gemma-4-e2b", "gemma-4-e4b" -> thinkingTokens
            else -> null
        }
}
