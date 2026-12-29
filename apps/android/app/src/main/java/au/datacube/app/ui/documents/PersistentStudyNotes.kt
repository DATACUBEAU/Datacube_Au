package au.datacube.app.ui.documents

import android.util.AtomicFile
import au.datacube.app.data.ExtractedTextStore
import au.datacube.app.data.rag.SequentialDocumentDigest
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Only completed notes are persisted; a changed or deleted source invalidates them. */
internal object PersistentStudyNotes {
    private val lock = Mutex()
    internal data class Saved(val text: String, val sources: List<SourceSnippet>, val sourceHash: String, val processedBlocks: Int = 0)
    private fun file(root: File, id: String): File {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        return File(root, "study-notes/$id.json")
    }

    suspend fun sourceHash(root: File, id: String): String? = withContext(Dispatchers.IO) {
        val source = ExtractedTextStore.fileFor(root,id)
        if (!source.isFile || source.length() > 100L * 1024 * 1024) return@withContext null
        val hash = MessageDigest.getInstance("SHA-256")
        source.inputStream().buffered().use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(bytes)
                if (n < 0) break
                hash.update(bytes,0,n)
            }
        }
        hash.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun load(root: File,id: String): Saved? = withContext(Dispatchers.IO) {
        lock.withLock {
            val target = file(root,id)
            if (!target.isFile || target.length() > 256_000) return@withLock null
            val hash = sourceHash(root,id) ?: return@withLock null
            val json = JSONObject(AtomicFile(target).openRead().bufferedReader().use { it.readText() })
            if (json.optInt("version") != 1 || json.optString("sourceHash") != hash) return@withLock null
            val raw = json.optJSONArray("sources") ?: return@withLock null
            val sources = (0 until minOf(raw.length(),8)).mapNotNull { i ->
                val item = raw.optJSONObject(i) ?: return@mapNotNull null
                SourceSnippet(item.optString("text").take(1300),
                    if (item.isNull("page")) null else item.optInt("page"))
            }
            val text = json.optString("text").take(12_000)
            val blocks = json.optInt("processedBlocks", 0).coerceAtLeast(0)
            if (text.isBlank() || (sources.isEmpty() && blocks == 0)) null else Saved(text,sources,hash,blocks)
        }
    }

    suspend fun save(root: File,id: String,expectedHash: String,text: String,sources: List<SourceSnippet>, processedBlocks: Int = 0) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                check(sourceHash(root,id) == expectedHash) { "The document changed. Regenerate notes." }
                require(text.isNotBlank() && (sources.isNotEmpty() || processedBlocks > 0))
                val target = file(root,id)
                check(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
                val rows = JSONArray()
                sources.take(8).forEach { rows.put(JSONObject().put("text",it.text.take(1300))
                    .put("page",it.page ?: JSONObject.NULL)) }
                val bytes = JSONObject().put("version",1).put("sourceHash",expectedHash)
                    .put("text",text.take(12_000)).put("sources",rows).put("processedBlocks",processedBlocks).toString().toByteArray(Charsets.UTF_8)
                require(bytes.size <= 256_000)
                currentCoroutineContext().ensureActive()
                val atomic = AtomicFile(target)
                val output = atomic.startWrite()
                try {
                    output.write(bytes)
                    currentCoroutineContext().ensureActive()
                    atomic.finishWrite(output)
                } catch (e: Exception) { atomic.failWrite(output); throw e }
            }
        }


    private fun bookFile(root: File, id: String): File =
        File(file(root, id).parentFile, "$id.book.json")

    suspend fun loadBook(root: File, id: String, hash: String?): SmartNotebook? = withContext(Dispatchers.IO) {
        lock.withLock {
            val target = bookFile(root, id)
            if (!target.isFile || target.length() !in 1L..2_500_000L) return@withLock null
            try {
                val json = JSONObject(AtomicFile(target).openRead().bufferedReader().use { it.readText() })
                if (json.getString("hash") != (hash ?: sourceHash(root, id)) || json.getInt("version") != 1) return@withLock null
                val rows = json.getJSONArray("chapters")
                require(rows.length() in 1..NotebookPlan.LIMIT)
                val chapters = List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    val pages = row.getJSONArray("pages")
                    require(pages.length() <= 8)
                    NoteChapter(row.getString("text"), List(pages.length()) { pages.getInt(it) })
                }
                SmartNotebook(NoteDepth.valueOf(json.getString("depth")), json.getString("focus"),
                    json.getString("model"), json.getBoolean("compact"), json.getInt("total"),
                    chapters, json.getBoolean("sampled"))
            } catch (_: org.json.JSONException) { null }
              catch (_: IllegalArgumentException) { null }
        }
    }

    suspend fun saveBook(root: File, id: String, hash: String, book: SmartNotebook) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                check(sourceHash(root, id) == hash) { "Source changed. Start a new notebook." }
                val rows = JSONArray()
                book.chapters.forEach { chapter ->
                    rows.put(JSONObject().put("text", chapter.text).put("pages", JSONArray(chapter.pages)))
                }
                val bytes = JSONObject().put("version", 1).put("hash", hash)
                    .put("focus", book.focus).put("depth", book.depth.name).put("model", book.model)
                    .put("compact", book.compact).put("total", book.total).put("sampled", book.sampled)
                    .put("chapters", rows).toString().toByteArray(Charsets.UTF_8)
                require(bytes.size <= 2_500_000)
                val target = bookFile(root, id)
                check(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
                val atomic = AtomicFile(target)
                currentCoroutineContext().ensureActive()
                val out = atomic.startWrite()
                try {
                    out.write(bytes)
                    currentCoroutineContext().ensureActive()
                    atomic.finishWrite(out)
                } catch (e: Exception) { atomic.failWrite(out); throw e }
            }
        }

    private fun forecastFile(root: File, id: String) = File(file(root,id).parentFile, "$id.forecast.json")

    // Store ranked evidence and matching paper names. Never copy attached paper text to disk here.
    suspend fun saveForecast(root: File, id: String, hash: String, topics: List<ExamTopic>, names: List<String>) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                check(sourceHash(root,id) == hash) { "Document changed." }
                val rows = JSONArray()
                for (topic in topics) {
                    currentCoroutineContext().ensureActive()
                    rows.put(JSONObject().put("name",topic.name).put("quote",topic.evidence)
                        .put("page",topic.page ?: 0).put("type",topic.kind).put("count",topic.occurrences)
                        .put("papers",JSONArray(topic.papers)).put("heading",topic.heading))
                }
                val data = JSONObject().put("hash",hash).put("version",1).put("papers",JSONArray(names))
                    .put("topics",rows).toString().toByteArray(Charsets.UTF_8)
                require(data.size <= 8_000_000)
                val target = forecastFile(root,id)
                check(target.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
                val atomic = AtomicFile(target)
                val out = atomic.startWrite()
                try {
                    out.write(data)
                    currentCoroutineContext().ensureActive()
                    atomic.finishWrite(out)
                } catch (e: Exception) { atomic.failWrite(out); throw e }
            }
        }

    suspend fun loadForecast(root: File, id: String): Pair<List<ExamTopic>, List<String>>? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val target = forecastFile(root,id)
                if (!target.isFile || target.length() !in 1..8_000_000L) return@withLock null
                val json = JSONObject(AtomicFile(target).openRead().bufferedReader().use { it.readText() })
                if (json.getInt("version") != 1 || json.getString("hash") != sourceHash(root,id)) return@withLock null
                fun names(row: JSONObject): List<String> {
                    val array = row.getJSONArray("papers")
                    require(array.length() <= 5)
                    return List(array.length()) { array.getString(it) }
                }
                val rows = json.getJSONArray("topics")
                require(rows.length() in 1..4096)
                val topics = List(rows.length()) {
                    val row = rows.getJSONObject(it)
                    ExamTopic(row.getString("name"), row.getString("quote"), row.getInt("page").takeIf { it > 0 },
                        null, row.getString("type"), row.getInt("count"), names(row), row.getBoolean("heading"))
                }
                topics to names(json)
            }
        }

    suspend fun delete(root: File,id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            AtomicFile(file(root,id)).delete()
            AtomicFile(bookFile(root,id)).delete()
            AtomicFile(forecastFile(root,id)).delete()
        }
        SequentialDocumentDigest.delete(root,id)
    }
}
