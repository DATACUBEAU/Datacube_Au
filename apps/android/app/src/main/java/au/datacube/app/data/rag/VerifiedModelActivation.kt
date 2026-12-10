package au.datacube.app.data.rag

import android.os.Build
import android.system.Os
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Process-local verification receipts for immutable, app-private model files.
 * All access is serialized by LocalComputeGate. Never persist a receipt, and
 * never reuse it when a model's file identity or expected publisher digest changes.
 * If reliable file identity cannot be read, perform the full hash every time.
 */
internal object VerifiedModelActivation {
    internal data class Identity(
        val path: String,
        val device: Long,
        val inode: Long,
        val bytes: Long,
        val modifiedMs: Long,
        val changedSeconds: Long,
        val publisherSha256: String,
        val changedNanos: Long = 0
    )

    internal class Receipts {
        private val entries = LinkedHashMap<String, Identity>(4, .75f, true)
        fun contains(identity: Identity?): Boolean =
            identity != null && entries[identity.path] == identity
        fun remember(identity: Identity?) {
            if (identity == null) return
            entries[identity.path] = identity
            while (entries.size > 4) entries.remove(entries.keys.first())
        }
        fun clear() = entries.clear()
    }

    private val receipts = Receipts()

    internal fun identity(file: File, expected: String): Identity? = runCatching {
        // API 26 exposes only whole-second ctime. Hash on each activation there.
        if (Build.VERSION.SDK_INT < 27) return null
        val canonical = file.canonicalFile
        val stat = Os.stat(canonical.path)
        require(stat.st_size > 0 && file.isFile)
        Identity(canonical.path, stat.st_dev, stat.st_ino, stat.st_size,
            canonical.lastModified(), stat.st_ctim.tv_sec, expected, stat.st_ctim.tv_nsec)
    }.getOrNull()

    /** Returns true when a prior successful checksum receipt was reused. */
    suspend fun verify(file: File, expected: String, failureMessage: String): Boolean {
        val before = identity(file, expected)
        if (receipts.contains(before)) return true
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == expected) { failureMessage }
        val after = identity(file, expected)
        check(before == null || before == after) { "Model file changed during verification. Restore the model and retry." }
        if (before != null && before == after) receipts.remember(after)
        return false
    }

    /** Called for explicit model release, not automatic memory-pressure eviction. */
    fun clear() = receipts.clear()
}

/** A resident native engine may serve a compatible request only while its
 * verified artifact identity and initialization configuration still match.
 * Unknown identity deliberately disables warm reuse. */
internal data class VerifiedChatEngineKey(
    val identity: VerifiedModelActivation.Identity?,
    val contextWindow: Int?,
    val audio: Boolean,
    val vision: Boolean
) {
    fun canServe(current: VerifiedModelActivation.Identity?, window: Int?,
        needsAudio: Boolean = false, needsVision: Boolean = false): Boolean =
        identity != null && identity == current && contextWindow == window &&
            (!needsAudio || audio) && (!needsVision || vision)
}
