package au.datacube.app.data.rag

import android.content.Context
import au.datacube.app.data.ExtractedTextStore
import au.datacube.app.data.LocalDocument
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class CrossDocumentEvidence(
    val documentId: String,
    val documentName: String,
    val page: Int?,
    val text: String,
    val score: Int
)

/**
 * Bounded, purely local cross-document retrieval. Only indexed/readable
 * extracted text is searched; never claims to cover scans awaiting OCR.
 *
 * Documents are evaluated sequentially to limit phone memory and thermal load.
 * A larger production index can replace this search contract later.
 */
class CrossDocumentSearch(
    private val filesDir: File,
    private val appContext: Context? = null
) {
    constructor(context: Context) : this(context.filesDir, context.applicationContext)
    suspend fun search(
        documents: List<LocalDocument>,
        query: String,
        limit: Int = 5,
        effort: AuEffort = AuEffort.BALANCED,
        semanticQuery: String = query
    ): List<CrossDocumentEvidence> = withContext(Dispatchers.IO) {
        if (query.isBlank() || documents.isEmpty()) return@withContext emptyList()
        require(limit in 1..8)
        val result = mutableListOf<CrossDocumentEvidence>()
        val tokens = query.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 2 && it !in STOP_WORDS }.distinct()
        val mode = appContext?.let { AuRuntimePreferences(it).retrievalMode() } ?: AuRetrievalMode.KEYWORD
        if (tokens.isEmpty() && mode == AuRetrievalMode.KEYWORD) return@withContext emptyList()

        val persistent = appContext?.let { LocalPassageIndex(it) }
        try {
        for (document in documents) {
            currentCoroutineContext().ensureActive()
            val file = ExtractedTextStore.fileFor(filesDir, document.id)
            if (!file.isFile || file.length() <= 0L) continue
            // FTS4 indexes cover the complete extracted file. Older documents
            // without an index keep the original bounded keyword fallback.
            val indexed = runCatching {
                if (persistent?.hasCurrent(document.id, file) == true)
                    persistent.search(document.id, query, file, limit = 4)
                else null
            }.getOrElse { if (it is CancellationException) throw it; null }
            if (indexed != null) {
                indexed.forEach { passage ->
                    val titleHits = tokens.count { document.name.lowercase().contains(it) }
                    result += CrossDocumentEvidence(
                        documentId = document.id,
                        documentName = document.name,
                        page = passage.page,
                        text = passage.text.take(1100),
                        score = passage.score + titleHits * 4
                    )
                }
                continue
            }
            val preview = try {
                file.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(MAX_CHARACTERS_PER_DOCUMENT)
                    val size = reader.read(buffer)
                    if (size <= 0) "" else String(buffer, 0, size)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                continue
            }
            if (preview.isBlank()) continue
            val chunks = RagTextChunker(maxChunks = 220).chunk(document.id, preview)
            val matches = RagBm25Index(chunks).search(query, limit = 3)
            for (chunk in matches) {
                val text = chunk.text.trim()
                val words = text.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")).toSet()
                val matched = tokens.count { it in words }
                val titleMatches = tokens.count { document.name.lowercase().contains(it) }
                if (matched == 0) continue
                result += CrossDocumentEvidence(
                    documentId = document.id,
                    documentName = document.name,
                    page = chunk.page,
                    text = text.take(1100),
                    score = (matched * 8) + (titleMatches * 4) +
                        minOf(text.length / 120, 5)
                )
            }
        }
        val keyword = rankEvidence(result, limit, tokens)
        val context = appContext
        if (mode == AuRetrievalMode.KEYWORD || context == null) return@withContext keyword
        if (mode == AuRetrievalMode.HYBRID && AuInteractiveLatency.canUseLexicalOnly(query,
                effort.forDevice(context), keyword.firstOrNull()?.text)) return@withContext keyword
        val semantic = LocalSemanticSearch(context)
        val vector = try {
            if (!semantic.supported() || documents.none { semantic.hasIndexed(it.id) }) null
            else LocalEmbeddingRuntime.embed(context, semanticQuery.take(6_000), cacheQuery = true)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (vector == null) return@withContext keyword
        val vectorHits = mutableListOf<Pair<CrossDocumentEvidence, Double>>()
        for (document in documents) {
            currentCoroutineContext().ensureActive()
            val hits = try {
                semantic.search(document.id, semanticQuery, maxResults = limit, preparedQuery = vector)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            hits.forEach { hit ->
                vectorHits += CrossDocumentEvidence(document.id, document.name, hit.page, hit.text, 0) to hit.score
            }
        }
        val rankedVectors = vectorHits.sortedByDescending { it.second }.map { it.first }
        if (rankedVectors.isEmpty()) return@withContext keyword
        val selected = if (mode == AuRetrievalMode.VECTOR) rankedVectors.take(limit) else {
            fun evidence(hit: CrossDocumentEvidence) = RagEvidence(hit.text, hit.page, hit.documentId, hit.documentName)
            val fused = GroundedRagPlanner.fuse(keyword.map(::evidence), rankedVectors.take(limit * 2).map(::evidence), limit, query)
            fused.mapIndexedNotNull { i, item ->
                val id = item.documentId ?: return@mapIndexedNotNull null
                CrossDocumentEvidence(id, item.documentName ?: id, item.page, item.text, limit - i)
            }
        }
        selected

        } finally {
            persistent?.close()
        }
    }

    companion object {
        // Reserve a passage for each explicitly named document before filling the remaining budget.
        // Without a title match, ordinary relevance ranking is unchanged.
        internal fun rankEvidence(candidates: List<CrossDocumentEvidence>, limit: Int, tokens: List<String>): List<CrossDocumentEvidence> {
            val ranked = candidates.sortedWith(compareByDescending<CrossDocumentEvidence> { it.score }
                .thenBy { it.documentName }.thenBy { it.documentId })
                .distinctBy { Triple(it.documentId, it.page, it.text) }
            val named = ranked.filter { evidence ->
                val titleTokens = evidence.documentName.substringBeforeLast('.').lowercase(Locale.ROOT)
                    .split(Regex("""[^\p{L}\p{N}]+""")).toSet()
                tokens.any { it.length >= 3 && it in titleTokens }
            }.distinctBy { it.documentId }.take(limit)
            return (named + ranked).distinctBy { Triple(it.documentId,it.page,it.text) }.take(limit)
        }
        // Bound each scan, irrespective of original document size, to prevent
        // the global chat allocating huge extracted PDFs in one phone heap.
        const val MAX_CHARACTERS_PER_DOCUMENT = 240_000
        private val STOP_WORDS = setOf(
            "about", "this", "that", "from", "what", "when", "with", "would",
            "could", "should", "which", "give", "tell", "explain", "please",
            "summary", "summarize", "your", "document", "documents", "across",
            "these", "those", "have", "their", "there", "compare", "comparison", "between", "versus", "difference", "differences", "pdf", "is", "it", "of", "to", "in", "on", "as", "at", "be", "by", "an", "or", "do", "me", "how", "why", "the", "and", "my", "are", "for", "you"
        )
    }
}
