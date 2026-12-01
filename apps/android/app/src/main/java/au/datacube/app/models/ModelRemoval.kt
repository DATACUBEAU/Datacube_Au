package au.datacube.app.models

import android.content.Context
import androidx.work.WorkManager
import au.datacube.app.data.rag.LocalComputeGate
import au.datacube.app.data.rag.LocalGenerativeEngine
import au.datacube.app.data.rag.LocalEmbeddingRuntime
import au.datacube.app.data.rag.VerifiedModelActivation
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Remove only installed model weights. No access to the external backup folder,
 * account data, document files, or conversation history. */
internal object ModelRemoval {
    private val locks = ModelCatalog.models.associate { it.id to Mutex() }
    fun lockFor(id: String): Mutex = requireNotNull(locks[id]) { "Unknown model." }

    suspend fun remove(context: Context, id: String) = withContext(Dispatchers.IO + NonCancellable) {
        val app = context.applicationContext
        val lock = lockFor(id)
        check(lock.tryLock()) { "This model is being downloaded or backed up. Finish or cancel that task first." }
        try {
            val work = WorkManager.getInstance(app)
            val names = listOfNotNull(
                VerifiedModelDownloads.find(id)?.let { VerifiedModelDownloadManager.workName(id) },
                "datacube-model-vault-$id")
            check(names.none { name -> work.getWorkInfosForUniqueWork(name).get().any { !it.state.isFinished } }) {
                "Finish or cancel the active download or backup before removing this model."
            }
            ModelVaultStore.withIdleBackup {
                check(!LocalComputeGate.interactivePending() && LocalComputeGate.mutex.tryLock()) {
                    "AU is using a model. Stop generation or wait until the current operation finishes."
                }
                try {
                    check(!LocalComputeGate.interactivePending()) { "AU is preparing a response. Try again when idle." }
                    val spec = ModelCatalog.find(id)
                    when (spec.role) {
                        ModelRole.GENERATION -> LocalGenerativeEngine.releaseAdmitted()
                        ModelRole.EMBEDDING -> LocalEmbeddingRuntime.closeAdmitted()
                        ModelRole.VOICE -> Unit // Neural speech releases its engine before exiting the compute gate.
                    }
                    VerifiedModelActivation.clear()
                    val removed = removeInstalledDirectory(app.filesDir, id)
                    if (spec.role == ModelRole.GENERATION) {
                        val prefs = app.getSharedPreferences("datacube_chat_model_selection", Context.MODE_PRIVATE)
                        if (prefs.getString("selected_id", null) == id) prefs.edit().remove("selected_id").apply()
                    }
                    removed
                } finally { LocalComputeGate.mutex.unlock() }
            }
        } finally { lock.unlock() }
    }

    /** Rename out of installed first so an incomplete deletion cannot be used
     * as a model. Walk without following symlinks. Only a catalog ID is accepted. */
    internal fun removeInstalledDirectory(filesDir: File, id: String): Boolean {
        require(ModelCatalog.models.any { it.id == id }) { "Unknown model." }
        val root = File(filesDir.canonicalFile, "models/installed")
        val source = File(root, id)
        require(root.canonicalFile == root.absoluteFile && source.canonicalFile == source.absoluteFile &&
            !Files.isSymbolicLink(source.toPath())) { "Unsafe installed model directory." }
        check(source.isDirectory) { "This model is no longer installed." }
        val retired = File(root.parentFile, ".removed-" + UUID.randomUUID())
        check(source.renameTo(retired)) { "Could not remove model from installed storage." }
        return runCatching {
            Files.walk(retired.toPath()).use { paths ->
                paths.sorted(java.util.Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
            true
        }.getOrDefault(false)
    }
}
