package au.datacube.app.data

import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import org.json.JSONObject

/**
 * A bounded recovery receipt for the existing PDF extraction staging file.
 * The caller flushes and syncs the text before committing a receipt. Uncommitted
 * suffix bytes are truncated on recovery, never exposed as finished text.
 * Only the durable document worker opts in; transient attachment extraction
 * retains its original cancellation and cleanup semantics.
 */
internal class PdfExtractionCheckpoint(
    private val source: File,
    private val destination: File,
    private val pageCount: Int
) {
    private val sourceBytes = source.length()
    private val sourceModified = source.lastModified()
    private val temporary = File(destination.parentFile, destination.name + ".tmp")
    private val receipt = AtomicFile(receiptFile(destination))

    internal data class State(
        val nextPage: Int,
        val bytes: Long,
        val characters: Long,
        val readable: Boolean,
        val preview: String,
        val previewPages: Int
    )

    fun sourceCurrent(): Boolean =
        source.isFile && source.length() == sourceBytes && source.lastModified() == sourceModified

    fun restore(): State? {
        val state = try {
            if (!temporary.isFile || !sourceCurrent()) return null
            val json = receipt.openRead().use { input ->
                val buffer = ByteArray(MAX_RECEIPT_BYTES + 1)
                var count = 0
                while (count < buffer.size) {
                    val read = input.read(buffer, count, buffer.size - count)
                    if (read < 0) break
                    count += read
                }
                require(count in 1..MAX_RECEIPT_BYTES)
                JSONObject(String(buffer, 0, count, Charsets.UTF_8))
            }
            require(json.getInt("version") == 1 &&
                json.getString("sourcePath") == source.absolutePath &&
                json.getLong("sourceBytes") == sourceBytes &&
                json.getLong("sourceModified") == sourceModified &&
                json.getInt("pageCount") == pageCount)
            State(json.getInt("nextPage"), json.getLong("bytes"), json.getLong("characters"),
                json.getBoolean("readable"), json.getString("preview"), json.getInt("previewPages"))
                .also {
                    require(it.nextPage in 1..pageCount &&
                        it.bytes in 1L..MAX_TEXT && it.characters in 1L..MAX_TEXT &&
                        it.bytes <= temporary.length() && it.previewPages in 0..minOf(5, it.nextPage) &&
                        it.preview.length <= 41_000)
                }
        } catch (_: Exception) {
            return null
        }
        RandomAccessFile(temporary, "rw").use { file -> file.setLength(state.bytes) }
        return state
    }

    /** The staged prefix must already be flushed and fsynced. */
    fun save(state: State) {
        if (!sourceCurrent()) throw IOException("The private PDF changed during extraction.")
        val bytes = JSONObject().put("version", 1)
            .put("sourcePath", source.absolutePath).put("sourceBytes", sourceBytes)
            .put("sourceModified", sourceModified).put("pageCount", pageCount)
            .put("nextPage", state.nextPage).put("bytes", state.bytes)
            .put("characters", state.characters).put("readable", state.readable)
            .put("preview", state.preview).put("previewPages", state.previewPages)
            .toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_RECEIPT_BYTES)
        val output = receipt.startWrite()
        try {
            output.write(bytes)
            receipt.finishWrite(output)
        } catch (failure: Exception) {
            receipt.failWrite(output)
            throw failure
        }
    }

    companion object {
        const val PAGE_INTERVAL = 8
        private const val MAX_RECEIPT_BYTES = 256_000
        private const val MAX_TEXT = 100L * 1024L * 1024L

        private fun receiptFile(destination: File): File =
            File(destination.parentFile, destination.name + ".checkpoint")

        fun clear(destination: File) {
            AtomicFile(receiptFile(destination)).delete()
            File(destination.parentFile, destination.name + ".tmp").delete()
        }
    }
}
