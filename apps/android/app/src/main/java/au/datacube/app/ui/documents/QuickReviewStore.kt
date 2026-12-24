package au.datacube.app.ui.documents

import android.util.AtomicFile
import au.datacube.app.data.LocalDocument
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class QuickReviewSession(
    val sourceKey: String,
    val cards: List<QuickReviewCard>,
    val index: Int = 0,
    val reviewed: Int = 0
)

/** Private, account/document-scoped snapshot. Reopening does not regenerate the questions. */
internal object QuickReviewStore {
    private val lock = Mutex()
    private val safeId = Regex("[A-Za-z0-9_-]{1,80}")
    private fun folder(root: File, documentId: String): File {
        require(documentId.matches(safeId))
        return File(root, "quick-reviews/$documentId")
    }
    private fun file(root: File, account: String, documentId: String): File {
        require(account.matches(safeId))
        return File(folder(root, documentId), "$account.json")
    }
    // Imports are immutable and carry a content hash. Retain length/mtime checks
    // even for legacy documents without a stored SHA-256; never reread the whole
    // PDF on a fast reopen.
    private fun sourceKey(document: LocalDocument): String? {
        val source = File(document.privatePath)
        if (!source.isFile || source.length() != document.sizeBytes) return null
        return "${document.sha256.orEmpty()}:${document.createdAtEpochMs}:${document.sizeBytes}:${source.lastModified()}"
    }

    suspend fun open(root: File, account: String, document: LocalDocument, text: String?): QuickReviewSession? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val key = sourceKey(document) ?: return@withLock null
                val target = file(root, account, document.id)
                val previous = read(target, key)
                if (previous?.cards?.size == 5 || text.isNullOrBlank()) return@withLock previous
                val cards = (previous?.cards.orEmpty() + QuickReviewBuilder.build(text))
                    .distinctBy { it.source.lowercase(java.util.Locale.ROOT) }.take(5)
                if (cards.isEmpty()) return@withLock null
                if (previous?.cards == cards) return@withLock previous
                val session = previous?.copy(cards = cards) ?: QuickReviewSession(key, cards)
                write(target, session)
                session
            }
        }

    suspend fun save(root: File, account: String, document: LocalDocument, session: QuickReviewSession) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                check(sourceKey(document) == session.sourceKey) { "The document is no longer available." }
                val target = file(root, account, document.id)
                val stored = read(target, session.sourceKey)
                // An in-flight progress save must not discard newly appended cards.
                val cards = stored?.cards?.takeIf { it.take(session.cards.size) == session.cards } ?: session.cards
                val next = session.copy(cards = cards)
                write(target, next)
                next
            }
        }

    private fun read(target: File, key: String): QuickReviewSession? {
        if (!target.isFile || target.length() !in 1L..100_000L) return null
        return try {
            val json = JSONObject(AtomicFile(target).openRead().bufferedReader().use { it.readText() })
            if (json.getInt("version") != 1 || json.getString("sourceKey") != key) return null
            val rows = json.getJSONArray("cards")
            if (rows.length() !in 1..5) return null
            val cards = (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                val prompt = row.getString("prompt")
                val source = row.getString("source")
                require(prompt.isNotBlank() && prompt.length <= 800 && source.isNotBlank() && source.length <= 700)
                val page = if (row.isNull("page")) null else row.getInt("page").also { require(it > 0) }
                QuickReviewCard(prompt, source, page, row.getBoolean("originalQuestion"))
            }
            val index = json.getInt("index")
            val reviewed = json.getInt("reviewed")
            if (index !in 0..cards.size || reviewed !in 0..cards.size) null
            else QuickReviewSession(key, cards, index, reviewed)
        } catch (_: Exception) { null }
    }

    private suspend fun write(target: File, session: QuickReviewSession) {
        require(session.cards.size in 1..5 && session.index in 0..session.cards.size && session.reviewed in 0..session.cards.size)
        check(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
        val rows = JSONArray()
        session.cards.forEach { card ->
            rows.put(JSONObject().put("prompt", card.prompt).put("source", card.source)
                .put("page", card.page ?: JSONObject.NULL).put("originalQuestion", card.originalQuestion))
        }
        val bytes = JSONObject().put("version", 1).put("sourceKey", session.sourceKey)
            .put("cards", rows).put("index", session.index).put("reviewed", session.reviewed)
            .toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= 100_000)
        currentCoroutineContext().ensureActive()
        val atomic = AtomicFile(target)
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            currentCoroutineContext().ensureActive()
            atomic.finishWrite(output)
        } catch (failure: Exception) {
            atomic.failWrite(output)
            throw failure
        }
    }

    suspend fun delete(root: File, documentId: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            val directory = folder(root, documentId)
            check(directory.deleteRecursively() || !directory.exists()) { "Quick review cleanup incomplete" }
        }
    }
}
