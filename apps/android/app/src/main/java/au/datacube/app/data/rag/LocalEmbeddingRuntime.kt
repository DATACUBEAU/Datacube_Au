package au.datacube.app.data.rag

import android.content.Context
import android.os.Build
import au.datacube.app.auth.AuthSessionStore
import au.datacube.app.models.VerifiedModelDownloads
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import java.io.File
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
    private var activeIdentity: VerifiedModelActivation.Identity? = null
    private var healthVerifiedIdentity: VerifiedModelActivation.Identity? = null
    private val queryCache = VerifiedEmbeddingQueryCache()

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
            val identity = VerifiedModelActivation.identity(model, artifact.sha256)
            val useQueryCache = cacheQuery && !background
            if (useQueryCache) {
                val owner = AuthSessionStore(context.applicationContext).localUser()?.id
                queryCache.select(identity, owner)
                queryCache.get(text)?.let { cached ->
                    if (identity == VerifiedModelActivation.identity(model, artifact.sha256)) return@admit cached
                    queryCache.clear()
                    error("Search model changed during retrieval. Restore it and retry.")
                }
            }
            val resident = identity != null && activeIdentity == identity && active != null
            LocalComputeGate.prepare(context, LocalComputeGate.Engine.EMBEDDING, resident, model.length())
            if (!resident) {
                closeAdmitted()
                // Check publisher digest before opening the native engine.
                VerifiedModelActivation.verify(model, artifact.sha256,
                    "Search model failed publisher checksum verification. Re-download it.")
                val verified = VerifiedModelActivation.identity(model, artifact.sha256)
                check(identity == verified) { "Search model changed during verification. Retry." }
                val candidate = EmbeddingEngine(EmbeddingEngineConfig(
                    modelPath = model.absolutePath,
                    backend = Backend.CPU(),
                    visionBackend = null,
                    audioBackend = null,
                    cacheDir = context.cacheDir.absolutePath
                ))
                try {
                    candidate.initialize()
                    currentCoroutineContext().ensureActive()
                    if (verified == null || healthVerifiedIdentity != verified) {
                        val first = compute(candidate, "A textbook explains concepts and definitions.")
                        val repeated = compute(candidate, "A textbook explains concepts and definitions.")
                        val different = compute(candidate, "Ocean tides follow gravitational forces.")
                        check(first.size == repeated.size && first.size == different.size &&
                            DenseVectorCodec.cosine(first, repeated) >= .99 && DenseVectorCodec.cosine(first, different) < .99999) {
                            "Search model failed the real-vector activation health check."
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    check(verified == VerifiedModelActivation.identity(model, artifact.sha256)) {
                        "Search model changed during activation. Retry."
                    }
                    healthVerifiedIdentity = verified
                    active = candidate
                    activeIdentity = verified
                } catch (failure: Throwable) {
                    runCatching { candidate.close() }
                    throw failure
                }
            }
            val vector = compute(checkNotNull(active), text)
            currentCoroutineContext().ensureActive()
            if (identity != VerifiedModelActivation.identity(model, artifact.sha256)) {
                queryCache.clear()
                healthVerifiedIdentity = null
                closeAdmitted()
                error("Search model changed during retrieval. Restore it and retry.")
            }
            if (useQueryCache) queryCache.put(text, vector)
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

    suspend fun close() = mutex.withLock {
        closeAdmitted()
        queryCache.clear()
        healthVerifiedIdentity = null
        VerifiedModelActivation.clear()
    }

    internal fun closeAdmitted() {
        val previous = active
        active = null
        activeIdentity = null
        previous?.close()
    }
}
