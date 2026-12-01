package au.datacube.app.models

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.OpenableColumns
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class ModelRole { EMBEDDING, GENERATION, VOICE }

/** Licensed weights are obtained on the publisher's website, then imported through Android. */
data class ModelSpec(
    val id: String,
    val name: String,
    val role: ModelRole,
    val sourcePage: String,
    val minRamGb: Int,
    val description: String
)

object ModelCatalog {
    val models = listOf(
        ModelSpec(
            "kokoro-82m-cpu", "Kokoro · Neural voices", ModelRole.VOICE,
            "https://huggingface.co/litert-community/Kokoro-82M",
            4, "Natural offline narration · 54 voices · capable phones only; use Android voice if slow"
        ),
        ModelSpec(
            "embeddinggemma-2-270m", "EmbeddingGemma 2 · 270M", ModelRole.EMBEDDING,
            "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm",
            3, "Offline semantic search · downloadable"
        ),
        ModelSpec(
            "embeddinggemma-300m", "EmbeddingGemma 300M", ModelRole.EMBEDDING,
            "https://huggingface.co/litert-community/embeddinggemma-300m",
            2, "For local document search"
        ),
        ModelSpec(
            "gemma-4-e2b", "Gemma 4 E2B", ModelRole.GENERATION,
            "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm",
            6, "Balanced offline chat"
        ),
        ModelSpec(
            "gemma-4-e4b", "Gemma 4 E4B", ModelRole.GENERATION,
            "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm",
            8, "Advanced offline chat"
        ),
        ModelSpec("smollm2-360m", "SmolLM2 360M Instruct", ModelRole.GENERATION,
            "https://huggingface.co/litert-community/SmolLM2-360M-Instruct", 3,
            "Lightweight experimental chat · 374 MB · physical-device test required"),
        ModelSpec("qwen2-0.5b-litert", "Qwen2 0.5B Instruct", ModelRole.GENERATION,
            "https://huggingface.co/litert-community/Qwen2-0.5B-Instruct", 3,
            "Lightweight experimental chat · official INT8 export · 647 MB"),
        ModelSpec("qwen2.5-0.5b", "Qwen2.5 0.5B Instruct", ModelRole.GENERATION,
            "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct", 3,
            "Lightweight candidate · LiteRT-LM format verification pending"),
        ModelSpec("gemma3-1b", "Gemma 3 1B IT", ModelRole.GENERATION,
            "https://huggingface.co/litert-community/Gemma3-1B-IT", 4,
            "Compact experimental INT4 · authorized import only · 584 MB"),
        ModelSpec("qwen2.5-1.5b", "Qwen2.5 1.5B Instruct", ModelRole.GENERATION,
            "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct", 5,
            "Mid-range experimental chat · INT8 · 1.60 GB"),
        ModelSpec("qwen3-1.7b", "Qwen3 1.7B", ModelRole.GENERATION,
            "https://huggingface.co/litert-community/Qwen3-1.7B", 5,
            "Mid-range experimental chat · INT4 · 977 MB"),
        ModelSpec(
            "qwen3-0.6b-litert", "Qwen3 0.6B", ModelRole.GENERATION,
            "https://huggingface.co/litert-community/Qwen3-0.6B",
            3, "Lightweight model · verified public download"
        )
    )
    fun find(id: String): ModelSpec = requireNotNull(models.firstOrNull { it.id == id })
}

data class DeviceCapability(
    val ramGb: Int,
    val freeStorageGb: Int,
    val architecture: String,
    val recommendedModel: String,
    val availableRamMiB: Long = -1,
    val cpuCores: Int = 0,
    val lowMemory: Boolean = false,
    val vulkanAdvertised: Boolean = false
)

object DeviceCapabilityScanner {
    fun scan(context: Context): DeviceCapability {
        val memoryInfo = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memoryInfo)
        val freeBytes = StatFs(context.filesDir.path).availableBytes
        val ramGb = (memoryInfo.totalMem / 1_073_741_824L).toInt().coerceAtLeast(1)
        val freeGb = (freeBytes / 1_073_741_824L).toInt().coerceAtLeast(0)
        val recommended = ModelRecommendations.bestChatModel(ramGb, freeGb)?.let {
            ModelCatalog.find(it).name
        } ?: "Search model only"
        return DeviceCapability(
            ramGb, freeGb, if (Build.SUPPORTED_ABIS.contains("arm64-v8a")) "arm64-v8a" else Build.SUPPORTED_ABIS.firstOrNull() ?: "Unknown", recommended,
            memoryInfo.availMem / 1_048_576L, Runtime.getRuntime().availableProcessors(), memoryInfo.lowMemory,
            context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        )
    }
}

data class InstalledModel(val id: String, val bytes: Long, val fingerprint: String)

/**
 * Imports downloaded model files without ever writing partial files to the installed folder.
 * SHA-256 hashes are for local corruption detection; publisher authenticity requires a trusted
 * upstream checksum and is not claimed by this importer.
 */
class LocalModelLibrary(private val context: Context) {
    private val root = File(context.filesDir, "models/installed")
    private val stagingRoot = File(context.filesDir, "models/.incoming")
    private val safeName = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,119}$")

    fun installed(id: String): Boolean =
        File(root, id).let { it.isDirectory && File(it, "local-manifest.txt").isFile }

    suspend fun install(spec: ModelSpec, uris: List<Uri>): InstalledModel = withContext(Dispatchers.IO) {
        require(uris.isNotEmpty()) { "Choose the model files first." }
        require(uris.size <= 32) { "Choose up to 32 files per model." }
        val expected = VerifiedModelDownloads.find(spec.id)
        val verifiedGeneration = if (spec.role == ModelRole.GENERATION) requireNotNull(expected) { "This chat model has no reviewed artifact." } else null
        if (verifiedGeneration != null) require(uris.size == 1) { "Choose the single compatible model file." }
        require(!installed(spec.id)) { "This model is already installed." }
        require(stagingRoot.mkdirs() || stagingRoot.isDirectory)
        val staging = File(stagingRoot, UUID.randomUUID().toString())
        check(staging.mkdir()) { "Cannot prepare model storage." }
        val seen = mutableSetOf<String>()
        var totalBytes = 0L
        val fingerprints = mutableListOf<String>()
        try {
            for (uri in uris) {
                val sourceName = context.contentResolver.query(
                    uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: "model-" + seen.size + ".bin"
                val name = verifiedGeneration?.fileName ?: sourceName
                require(safeName.matches(name) && name != "." && name != "..") {
                    "Unsafe model file name. Rename the file and retry."
                }
                require(seen.add(name)) { "Choose each model file only once." }
                val output = File(staging, name)
                val digest = MessageDigest.getInstance("SHA-256")
                val input = context.contentResolver.openInputStream(uri)
                    ?: error("Cannot open selected model file.")
                input.use { source ->
                    output.outputStream().buffered().use { target ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = source.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            totalBytes += count
                            require(totalBytes <= (verifiedGeneration?.maximumBytes ?: 8L * 1024 * 1024 * 1024)) {
                                "Selected model exceeds the 8 GB import limit."
                            }
                            digest.update(buffer, 0, count)
                            target.write(buffer, 0, count)
                        }
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                if (verifiedGeneration != null) require(hash == verifiedGeneration.sha256) { "Model checksum does not match the reviewed artifact. No files were installed." }
                fingerprints += name + "\t" + output.length() + "\t" + hash
            }
            require(totalBytes > 0L) { "The selected model files are empty." }
            File(staging, "local-manifest.txt").writeText(fingerprints.joinToString("\n", postfix = "\n"))
            check(root.mkdirs() || root.isDirectory)
            val destination = File(root, spec.id)
            require(!destination.exists()) { "Model directory already exists. No files were replaced." }
            check(staging.renameTo(destination)) { "Could not finalize model files." }
            InstalledModel(spec.id, totalBytes, fingerprints.first().substringAfterLast("\t"))
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }
}
