package au.datacube.app.data.rag

import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Account/document scoped atomic prefix checkpoints. Only committed section
 * responses are persisted; loss of the current process can never mark a partial
 * model response as complete. A caller must hold [exclusive] throughout generation
 * and recheck its source and selected model immediately before each save. */
internal object AuPresentationCheckpoint {
    private const val MAX_BYTES = 180_000
    private val identifier = Regex("[A-Za-z0-9_-]{1,80}")
    private val hash = Regex("[a-f0-9]{64}")
    private val locks = ConcurrentHashMap<String, Mutex>()

    data class Identity(
        val accountId: String,
        val documentId: String,
        val sourceHash: String,
        val scope: String,
        val modelId: String,
        val modelVersion: String,
        val visualSetting: String,
        val request: String,
        val plannerVersion: Int = AuPresentationPlanner.VERSION,
        val contractVersion: Int = AuPresentationRuntime.VERSION
    ) {
        init {
            require(accountId.isNotBlank() && accountId.length <= 160)
            require(AuPresentationCheckpoint.identifier.matches(documentId))
            require(AuPresentationCheckpoint.hash.matches(sourceHash) && AuPresentationCheckpoint.hash.matches(modelVersion))
            require(scope.isNotBlank() && scope.length <= 300)
            require(modelId.matches(Regex("[a-z0-9][a-z0-9._-]{1,80}")))
            require(visualSetting.length in 1..40)
            require(request.isNotBlank() && request.length <= AuChatInputLimits.MAX_MESSAGE_CHARS)
        }

        private fun fields(): List<String> = listOf(accountId, documentId, sourceHash, scope,
            modelId, modelVersion, visualSetting, request, plannerVersion.toString(), contractVersion.toString())

        // Length-prefix each part to avoid collisions from separators in free text.
        val key: String get() = MessageDigest.getInstance("SHA-256")
            .digest(fields().joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun directory(root: File, documentId: String): File {
        require(identifier.matches(documentId))
        return File(root, "study-presentations/$documentId")
    }

    // Scoped digest checkpoints and temporary inputs follow the same per-document
    // deletion and exclusive-generation rules as the presentation itself.
    internal fun scopedDigestRoot(root: File, identity: Identity): File =
        File(directory(root, identity.documentId), "scoped-digests/${identity.key}")

    private fun file(root: File, identity: Identity) =
        AtomicFile(File(directory(root, identity.documentId), "${identity.key}.json"))

    private fun lock(root: File, documentId: String): Mutex =
        locks.computeIfAbsent(directory(root, documentId).absolutePath) { Mutex() }

    suspend fun <T> exclusive(root: File, documentId: String, block: suspend () -> T): T =
        lock(root, documentId).withLock { block() }

    suspend fun load(root: File, identity: Identity, plan: AuPresentationPlanner.Plan): List<AuPresentationRuntime.SectionResult> =
        withContext(Dispatchers.IO) {
            val target = file(root, identity)
            // Check both current and potential backup size; AtomicFile handles
            // interruption recovery before reading the committed file.
            if (target.baseFile.length() > MAX_BYTES || File(target.baseFile.path + ".bak").length() > MAX_BYTES)
                return@withContext emptyList()
            try {
                val json = target.openRead().bufferedReader().use { JSONObject(it.readText()) }
                require(json.getString("identity") == identity.key)
                val rows = json.getJSONArray("sections")
                require(rows.length() <= plan.sections.size)
                List(rows.length()) { i ->
                    val row = rows.getJSONObject(i)
                    val section = plan.sections[i]
                    require(row.getInt("index") == section.index && row.getString("title") == section.title &&
                        row.getString("objective") == section.objective && row.getString("sourceEvidence") == section.sourceEvidence &&
                        row.getString("visual") == section.visual)
                    val explanation = row.getString("explanation")
                    val payload = row.optString("visualPayload").takeIf { it.isNotBlank() }
                    val raw = listOfNotNull(explanation, payload).joinToString("\n")
                    // Revalidate the saved result with today's actual renderer.
                    val validated = AuPresentationRuntime.validate(section, raw)
                    require(validated.explanation == explanation && validated.visualPayload == payload)
                    validated.copy(visualNote = row.optString("visualNote").take(200).takeIf { it.isNotBlank() } ?: validated.visualNote)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
        }

    suspend fun save(root: File, identity: Identity, plan: AuPresentationPlanner.Plan,
        completed: List<AuPresentationRuntime.SectionResult>) = withContext(Dispatchers.IO) {
        require(completed.isNotEmpty() && completed.map { it.section } == plan.sections.take(completed.size))
        val target = file(root, identity)
        val folder = requireNotNull(target.baseFile.parentFile)
        check(folder.isDirectory || folder.mkdirs()) { "Presentation storage is unavailable." }
        val rows = JSONArray()
        completed.forEach { result ->
            val section = result.section
            rows.put(JSONObject().put("index", section.index).put("title", section.title)
                .put("objective", section.objective).put("sourceEvidence", section.sourceEvidence)
                .put("visual", section.visual).put("explanation", result.explanation)
                .put("visualPayload", result.visualPayload.orEmpty()).put("visualNote", result.visualNote.orEmpty()))
        }
        val bytes = JSONObject().put("identity", identity.key).put("sections", rows)
            .toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES)
        currentCoroutineContext().ensureActive()
        val stream = target.startWrite()
        try {
            stream.write(bytes)
            currentCoroutineContext().ensureActive()
            target.finishWrite(stream)
        } catch (failure: Exception) {
            target.failWrite(stream)
            throw failure
        }
    }

    suspend fun deleteDocument(root: File, documentId: String) = withContext(Dispatchers.IO) {
        exclusive(root, documentId) {
            val folder = directory(root, documentId)
            check(!folder.exists() || folder.deleteRecursively()) { "Could not clear saved presentations." }
        }
    }
}
