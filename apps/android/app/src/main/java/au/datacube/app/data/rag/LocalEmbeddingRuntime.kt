package au.datacube.app.data.rag

import android.content.Context
import android.os.Build
import au.datacube.app.models.VerifiedModelDownloads
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Runs EmbeddingGemma 2 on device. This is a real model adapter: no simulated vectors.
 * One engine is retained and serialized to avoid concurrent device memory spikes.
 * A managed Android 9+ runtime is required; older devices retain BM25 search.
 */
object LocalEmbeddingRuntime {
    const val MODEL_ID = "embeddinggemma-2-270m"
    private val mutex = LocalComputeGate.mutex
    // Runtime version is part of the vector namespace; never mix previous vectors.
    const val INDEX_ID = "$MODEL_ID:litert-text-v2-structured"
    private var active: EmbeddingEngine? = null
    private var activePath: String? = null
    private var activeBytes = -1L
    private var activeModified = -1L
    private var healthVerifiedStamp: String? = null
    private var queryCacheStamp: String? = null
    private val queryCache = LinkedHashMap<String, FloatArray>(16, .75f, true)

    fun available(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val artifact = VerifiedModelDownloads.find(MODEL_ID) ?: return false
        val folder = File(context.filesDir, "models/installed/$MODEL_ID")
        return File(folder, artifact.fileName).isFile
    }

    suspend fun embed(context: Context, text: String, background: Boolean = false, cacheQuery: Boolean = false): FloatArray = withContext(Dispatchers.IO) {
        require(text.isNotBlank()) { "Cannot embed empty text." }
        require(text.length <= 6_000) { "Text must be chunked before embedding." }
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            "The selected embedding runtime requires Android 9 or newer."
        }
        LocalComputeGate.admit(interactive = !background) {
            currentCoroutineContext().ensureActive()
            val artifact = requireNotNull(VerifiedModelDownloads.find(MODEL_ID))
            val model = File(context.filesDir, "models/installed/$MODEL_ID/${artifact.fileName}")
            check(model.isFile) { "Download the EmbeddingGemma 2 search model first." }
            val stamp = model.absolutePath + ":" + model.length() + ":" + model.lastModified() + ":" + artifact.sha256
            if (queryCacheStamp != stamp) {
                queryCache.clear()
                queryCacheStamp = stamp
            }
            if (cacheQuery && !background) queryCache[text]?.let { return@admit it.copyOf() }
            LocalComputeGate.prepare(context, LocalComputeGate.Engine.EMBEDDING)
            if (activePath != model.absolutePath || activeBytes != model.length() ||
                activeModified != model.lastModified() || active == null) {
                active?.close()
                active = null
                // Check the full publisher digest when loading, even if files were imported manually.
                val actual = sha256(model)
                check(actual == artifact.sha256) {
                    "Search model failed publisher checksum verification. Re-download it."
                }
                val candidate = EmbeddingEngine(EmbeddingEngineConfig(
                    modelPath = model.absolutePath,
                    backend = Backend.CPU(),
                    visionBackend = null,
                    audioBackend = null,
                    cacheDir = context.cacheDir.absolutePath
                ))
                candidate.initialize()
                try {
                    if (healthVerifiedStamp != stamp) {
                    val first = compute(candidate, "A textbook explains concepts and definitions.")
                    val repeated = compute(candidate, "A textbook explains concepts and definitions.")
                    val different = compute(candidate, "Ocean tides follow gravitational forces.")
                    check(first.size == repeated.size && first.size == different.size &&
                        DenseVectorCodec.cosine(first, repeated) >= .99 && DenseVectorCodec.cosine(first, different) < .99999) {
                        "Search model failed the real-vector activation health check."
                    }
                    healthVerifiedStamp = stamp
                    }
                } catch (failure: Exception) {
                    runCatching { candidate.close() }
                    throw failure
                }
                active = candidate
                activePath = model.absolutePath
                activeBytes = model.length()
                activeModified = model.lastModified()
            }
            val vector = compute(checkNotNull(active), text)
            if (cacheQuery && !background) {
                queryCache[text] = vector.copyOf()
                while (queryCache.size > 16) queryCache.remove(queryCache.keys.first())
            }
            vector
        }
    }

    /** Explicit diagnostic uses the same verified production path as retrieval. */
    suspend fun healthCheck(context: Context): Int =
        embed(context, "Document search runtime health check.").size

    private fun compute(engine: EmbeddingEngine, text: String): FloatArray {
        val vector = engine.computeEmbedding(
            listOf(InputData.Text(text)), EmbeddingOptions(normalize = true)
        ).embedding.copyOf()
        require(vector.size in 128..4096 && vector.all { it.isFinite() } &&
            vector.sumOf { it.toDouble() * it.toDouble() } > 1e-8) {
            "Embedding output is invalid or empty."
        }
        return vector
    }

    private suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                if (n > 0) digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun close() = mutex.withLock {
        closeAdmitted()
        queryCache.clear()
        queryCacheStamp = null
    }

    internal fun closeAdmitted() {
        active?.close()
        active = null
        activePath = null
        activeBytes = -1L
        activeModified = -1L
    }
}
