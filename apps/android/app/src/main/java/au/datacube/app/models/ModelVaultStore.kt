package au.datacube.app.models

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** User-selected external folder that survives app uninstall. Re-selection is required after reinstall. */
class ModelVaultStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("datacube_model_vault", Context.MODE_PRIVATE)
    private val resolver get() = app.contentResolver

    data class Archive(val uri: Uri, val filename: String, val preview: ModelBackupPreview)

    fun folder(): Uri? {
        val uri = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse) ?: return null
        return uri.takeIf { saved ->
            resolver.persistedUriPermissions.any {
                it.uri == saved && it.isReadPermission && it.isWritePermission
            }
        }
    }

    fun selectFolder(uri: Uri) {
        require(uri.scheme == "content") { "Choose a folder through Android's file picker." }
        resolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        check(prefs.edit().putString(KEY_FOLDER, uri.toString()).commit()) {
            "Could not save model folder selection."
        }
    }

    /** Inspect archive headers to identify model IDs and roles without importing the weights. */
    suspend fun archives(): List<Archive> = withContext(Dispatchers.IO) {
        val manager = ModelBackupManager(app)
        entries().filter { it.first.endsWith(".zip", ignoreCase = true) }
            .sortedByDescending { it.first }
            .take(MAX_ARCHIVES)
            .mapNotNull { (name, uri) ->
                try {
                    Archive(uri, name, manager.inspectBackup(uri))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
    }

    /**
     * Writes to a .partial document; only verified, fully finished backups are renamed .zip.
     * The archive includes the model ID, path, file sizes and SHA-256 hashes.
     */
    suspend fun save(
        modelId: String,
        onProgress: suspend (writtenBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
        onStage: suspend (String) -> Unit = {}
    ): ModelBackupSummary = withContext(Dispatchers.IO) {
        saveMutex.withLock {
        check(ModelCatalog.models.any { it.id == modelId }) { "Unknown model type." }
        val dir = requireNotNull(folder()) { "Select your model folder first." }
        // Abandoned copies from an interrupted earlier backup cannot be mistaken for archives.
        entries().filter { (name, _) ->
            name.startsWith("DataCubeAU-$modelId-") && name.endsWith(".partial")
        }.forEach { (_, uri) ->
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
        }
        val rootId = DocumentsContract.getTreeDocumentId(dir)
        val vaultFolder = ensureFolder(dir, rootId, "DataCubeAU-Models")
        val modelFolder = ensureFolder(dir, DocumentsContract.getDocumentId(vaultFolder), modelId)
        val parent = modelFolder
        val partialName = ModelBackupManager.suggestedName(modelId).removeSuffix(".zip") + ".partial"
        val destination = DocumentsContract.createDocument(
            resolver, parent, "application/octet-stream", partialName
        ) ?: error("This folder cannot create a model archive.")
        try {
            val manager = ModelBackupManager(app)
            onStage("Writing model files to external storage")
            val summary = manager.exportBackup(destination, modelId, onProgress)
            // The destination may be a phone FileProvider, SD card or cloud-backed
            // SAF provider. Reopen it and verify all saved bytes BEFORE publishing.
            onStage("Verifying saved model archive")
            val verified = manager.verifySavedBackup(destination, modelId, summary, onProgress)
            val finalName = partialName.removeSuffix(".partial") + ".zip"
            val published = DocumentsContract.renameDocument(resolver, destination, finalName)
                ?: error("The selected folder could not publish the verified archive.")
            // Verify the renamed document is still readable; some providers move it.
            require(manager.inspectBackup(published).modelIds.contains(modelId)) {
                "The backup disappeared after saving. Select a different folder."
            }
            onStage("Backup complete and verified")
            verified
        } catch (cancelled: CancellationException) {
            runCatching { DocumentsContract.deleteDocument(resolver, destination) }
            throw cancelled
        } catch (error: Exception) {
            // Never leave a partial archive labelled as a recoverable backup.
            runCatching { DocumentsContract.deleteDocument(resolver, destination) }
            throw IllegalStateException(
                "Backup was not saved. The external folder may lack space or support for large files. " +
                    "Keep the model installed and try another folder. Details: " +
                    (error.message ?: error.javaClass.simpleName), error
            )
        }
        }
    }

    /** Reopen the actual published ZIP, not a cached download or worker status. */
    suspend fun verifyArchive(
        archive: Archive,
        onProgress: suspend (Long, Long) -> Unit = { _, _ -> }
    ): ModelBackupSummary = withContext(Dispatchers.IO) {
        val manager = ModelBackupManager(app)
        val current = manager.inspectBackup(archive.uri)
        require(current == archive.preview) { "This backup changed. Refresh and select it again." }
        manager.verifySavedBackup(archive.uri, current.modelIds.singleOrNull(),
            ModelBackupSummary(current.modelIds.size, current.fileCount, current.totalBytes),
            onProgress)
    }

    suspend fun latestArchive(modelId: String): Archive? =
        archives().filter { modelId in it.preview.modelIds }.maxByOrNull { it.filename }

    suspend fun restore(uri: Uri): ModelBackupSummary = withContext(Dispatchers.IO) {
        // ZIP header and internal path checks, hashes, duplicates and atomic install
        // are checked by ModelBackupManager.restoreBackup.
        ModelBackupManager(app).restoreBackup(uri)
    }

    /** Create user-owned folders, not app-specific storage erased on uninstall. */
    private fun ensureFolder(tree: Uri, parentId: String, name: String): Uri {
        val listing = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        resolver.query(
            listing,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == name &&
                    cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                }
            }
        }
        return DocumentsContract.createDocument(
            resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name
        ) ?: error("Selected folder doesn't support creating model directories.")
    }

    /** Read both legacy flat archives and the new DataCubeAU-Models/<id>/ hierarchy. */
    private fun entries(): List<Pair<String, Uri>> {
        val tree = requireNotNull(folder()) { "Choose your model folder again." }
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val fields = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val result = mutableListOf<Pair<String, Uri>>()
        fun scan(parentId: String, depth: Int) {
            if (depth > 2 || result.size >= MAX_ARCHIVES * 4) return
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            resolver.query(children, fields, null, null, null)?.use { cursor ->
                while (cursor.moveToNext() && result.size < MAX_ARCHIVES * 4) {
                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR &&
                        (name == "DataCubeAU-Models" ||
                            ModelCatalog.models.any { it.id == name })) {
                        scan(id, depth + 1)
                    } else if (name.startsWith("DataCubeAU-") &&
                        (name.endsWith(".zip", ignoreCase = true) ||
                            name.endsWith(".partial", ignoreCase = true))) {
                        result += name to DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    }
                }
            }
        }
        scan(rootId, 0)
        return result
    }

    companion object {
        private val saveMutex = Mutex()

        internal suspend fun <T> withIdleBackup(action: suspend () -> T): T {
            check(saveMutex.tryLock()) { "A model backup is running. Finish or cancel it before deleting a model." }
            try { return action() } finally { saveMutex.unlock() }
        }
        private const val KEY_FOLDER = "folder"
        private const val MAX_ARCHIVES = 64
    }
}
