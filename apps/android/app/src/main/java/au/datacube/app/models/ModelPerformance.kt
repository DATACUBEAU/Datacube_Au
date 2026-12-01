package au.datacube.app.models

import android.content.Context
import au.datacube.app.BuildConfig

/** A hardware-fit heuristic, NOT a percentage of measured speed. CPU core count
 * is only a weak signal; GPU acceleration is not assumed for the production CPU runtime. */
internal object ModelPerformance {
    data class Fit(val percent: Int, val label: String, val reason: String)
    fun fit(model: ModelSpec, device: DeviceCapability, installed: Boolean): Fit {
        if (device.architecture != "arm64-v8a") return Fit(0, "Unsupported", "ARM64 is required")
        if (device.lowMemory || device.ramGb < model.minRamGb)
            return Fit(15, "Not recommended", "Insufficient memory headroom")
        val artifact = VerifiedModelDownloads.find(model.id)
        val storage = device.freeStorageGb.toLong() * 1_073_741_824L
        if (!installed && artifact != null && storage < artifact.maximumBytes * 2 + 1_073_741_824L)
            return Fit(20, "Storage constrained", "Allow room for model, backup and documents")
        val headroom = (device.ramGb - model.minRamGb).coerceIn(0, 4)
        val available = if (device.availableRamMiB < 0) 0 else
            ((device.availableRamMiB - 768) / 256).coerceIn(-3, 4).toInt()
        val cores = if (device.cpuCores <= 0) 0 else device.cpuCores.coerceIn(1, 8)
        val score = (55 + headroom * 7 + available * 4 + cores * 2).coerceIn(20, 100)
        return Fit(score, if (score >= 80) "Good fit" else if (score >= 60) "Moderate fit" else "Limited headroom",
            "CPU inference · GPU acceleration not verified")
    }
    fun group(model: ModelSpec): String = when {
        model.minRamGb <= 3 -> "Light models"
        model.minRamGb <= 5 -> "Mid-range models"
        else -> "High-memory models"
    }
}

/** Last successful warm short-reply diagnostic on this exact installed model and
 * app build. No user prompt, document, or conversation data is retained. */
internal class ModelSpeedHistory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("au_model_speed_samples", Context.MODE_PRIVATE)
    private fun key(modelId: String): String? = VerifiedModelDownloads.find(modelId)?.let {
        "${BuildConfig.VERSION_CODE}:${it.sha256}"
    }
    data class Sample(val firstVisibleMs: Long, val totalMs: Long)
    fun save(modelId: String, firstVisibleMs: Long, totalMs: Long) {
        val k = key(modelId) ?: return
        if (firstVisibleMs < 0 || totalMs <= 0 || firstVisibleMs > totalMs) return
        prefs.edit().putLong("$k:first", firstVisibleMs).putLong("$k:total", totalMs).apply()
    }
    fun read(modelId: String): Sample? {
        val k = key(modelId) ?: return null
        val first = prefs.getLong("$k:first", -1)
        val total = prefs.getLong("$k:total", -1)
        return if (first >= 0 && total > 0 && first <= total) Sample(first, total) else null
    }
}
