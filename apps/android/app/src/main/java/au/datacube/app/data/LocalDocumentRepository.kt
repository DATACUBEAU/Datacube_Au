package au.datacube.app.data

import android.content.ContentResolver
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.room.withTransaction
import au.datacube.app.data.rag.LocalConversationThreads
import java.io.File
import java.util.UUID
import java.security.MessageDigest
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

data class ImportedDocument(
    val document: LocalDocument,
    val jobs: List<LocalJob>
)

class LocalDocumentRepository(
    private val database: DataCubeDatabase,
    private val filesDir: File
) {
    val documents: Flow<List<LocalDocument>> = database.documents().observeAll()

    suspend fun import(
        uri: Uri,
        resolver: ContentResolver,
        name: String
    ): ImportedDocument = withContext(Dispatchers.IO) {
        val extension = name.substringAfterLast('.', "").lowercase()
        require(extension in SUPPORTED_EXTENSIONS) {
            "Choose a PDF, TXT or Markdown file."
        }

        val id = UUID.randomUUID().toString()
        val folder = File(filesDir, "documents").apply { mkdirs() }
        val target = File(folder, id + "." + extension)

        var retained = false
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = resolver.openInputStream(uri)
                ?: error("The selected file could not be read.")
            input.use { source ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_DOCUMENT_BYTES) {
                            "Files must be 100 MB or smaller."
                        }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    require(total > 0L) { "The selected file is empty." }
                }
            }

            val sha256 = digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
            val mimeType = resolver.getType(uri)
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                ?: "application/octet-stream"
            val now = System.currentTimeMillis()
            val document = LocalDocument(
                id = id,
                name = name,
                extension = extension,
                mimeType = mimeType,
                sizeBytes = target.length(),
                privatePath = target.absolutePath,
                createdAtEpochMs = now,
                sha256 = sha256
            )
            val jobs = buildList {
                add(
                    LocalJob(
                        id = UUID.randomUUID().toString(),
                        kind = LocalJobKind.DOCUMENT_INTEGRITY_CHECK,
                        status = LocalJobStatus.QUEUED,
                        payloadJson = JSONObject().put("documentId", id).toString(),
                        progress = 0.0,
                        attempts = 0,
                        createdAtEpochMs = now,
                        updatedAtEpochMs = now
                    )
                )
                if (extension in TEXT_EXTRACTION_EXTENSIONS) {
                    add(
                        LocalJob(
                            id = "text-extract-$id",
                            kind = LocalJobKind.DOCUMENT_TEXT_EXTRACTION,
                            status = LocalJobStatus.QUEUED,
                            payloadJson = JSONObject().put("documentId", id).toString(),
                            progress = 0.0,
                            attempts = 0,
                            createdAtEpochMs = now,
                            updatedAtEpochMs = now
                        )
                    )
                }
            }

            // The document receipt and every initial processing job commit together.
            // WorkManager is scheduled only after this transaction succeeds.
            currentCoroutineContext().ensureActive()
            // A cancelled dispatcher handoff after a successful Room commit must
            // never unlink the library's private copy. Only protect the commit.
            val persistedDocument = withContext(NonCancellable) {
                database.withTransaction {
                    // Check and insert in one transaction so repeated or concurrent
                    // imports of the same content cannot create duplicate library rows.
                    val existing = database.documents().findByContentHash(sha256, extension)
                    if (existing != null) {
                        existing
                    } else {
                        database.documents().insert(document)
                        jobs.forEach { database.jobs().insert(it) }
                        document
                    }
                }.also { retained = it.id == document.id }
            }
            ImportedDocument(persistedDocument, if (persistedDocument.id == document.id) jobs else emptyList())
        } finally {
            if (!retained) target.delete()
        }
    }

    suspend fun jobsForDocument(id: String): List<LocalJob> =
        database.jobs().documentJobCandidates(id).filter { job ->
            runCatching { JSONObject(job.payloadJson).optString("documentId") == id }.getOrDefault(false)
        }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        currentCoroutineContext().ensureActive()
        // After the library entry disappears a retry must still be able to locate
        // the files. Finish all independent cleanup even if one store fails.
        withContext(NonCancellable) {
            val document = database.withTransaction {
                val existing = database.documents().find(id)
                jobsForDocument(id).forEach { database.jobs().deleteById(it.id) }
                database.documents().delete(id)
                existing
            }
            var incomplete = false
            suspend fun remove(action: suspend () -> Unit) {
                try { action() } catch (_: Exception) { incomplete = true }
            }
            fun unlink(file: File) {
                check(file.delete() || !file.exists()) { "File cleanup incomplete" }
            }
            if (document != null) {
                remove { unlink(File(document.privatePath)) }
            } else {
                // Imports use a UUID and the validated lowercase extension.
                for (ext in SUPPORTED_EXTENSIONS) remove { unlink(File(filesDir, "documents/$id.$ext")) }
            }
            val extracted = ExtractedTextStore.fileFor(filesDir, id)
            remove { unlink(extracted) }
            remove {
                val preview = ExtractedTextStore.earlyFileFor(extracted)
                unlink(preview)
                unlink(File(preview.parentFile, preview.name + ".tmp"))
            }
            remove { PdfExtractionCheckpoint.clear(extracted) }
            val threads = LocalConversationThreads(filesDir)
            remove { au.datacube.app.data.rag.AuPresentationCheckpoint.deleteDocument(filesDir, id) }
            remove { au.datacube.app.ui.documents.PersistentStudyNotes.delete(filesDir, id) }
            remove { au.datacube.app.ui.documents.QuickReviewStore.delete(filesDir, id) }
            remove { threads.clear(id) }
            remove { threads.clearCollectionDocumentChats(id) }
            remove { au.datacube.app.audio.PodcastOverviewSession.delete(id, filesDir) }
            remove { threads.redactDeletedDocument(id) }
            remove { au.datacube.app.ui.voice.LocalVoiceNoteRecorder.clearOwner(filesDir, id) }
            check(!incomplete) { "Document cleanup incomplete" }
        }
    }

    companion object {
        private const val MAX_DOCUMENT_BYTES = 100L * 1024L * 1024L
        private val SUPPORTED_EXTENSIONS = setOf("pdf", "txt", "md")
        private val TEXT_EXTRACTION_EXTENSIONS = setOf("pdf", "txt", "md")
    }
}
