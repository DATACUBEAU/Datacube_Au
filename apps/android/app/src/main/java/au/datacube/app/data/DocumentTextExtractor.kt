package au.datacube.app.data

import android.os.ParcelFileDescriptor
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import io.legere.pdfiumandroid.PdfPasswordException
import io.legere.pdfiumandroid.suspend.PdfiumCoreKt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class ExtractedDocumentText(
    val bytesWritten: Long,
    val charactersWritten: Long
)

interface DocumentTextExtractor {
    suspend fun extract(
        source: File,
        destination: File,
        onProgress: suspend (Double) -> Unit
    ): ExtractedDocumentText
}

class PlainTextDocumentExtractor : DocumentTextExtractor {
    override suspend fun extract(
        source: File,
        destination: File,
        onProgress: suspend (Double) -> Unit
    ): ExtractedDocumentText = withContext(Dispatchers.IO) {
        if (!source.isFile || source.length() <= 0L) {
            throw TextExtractionRejectedException("The private document file is unavailable.")
        }
        val sourceBytes = source.length()
        if (sourceBytes > MAX_SOURCE_BYTES) {
            throw TextExtractionRejectedException(
                "Text files larger than 100 MB are not extracted on this device."
            )
        }

        val parent = destination.parentFile
            ?: throw IOException("The private extraction destination is invalid.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create the private extraction directory.")
        }
        val temporary = File(parent, destination.name + ".tmp")

        try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            var charactersWritten = 0L
            var charactersRead = 0L
            var lastProgressAt = 0L

            FileInputStream(source).use { input ->
                BufferedReader(InputStreamReader(input, decoder)).use { reader ->
                    BufferedWriter(
                        OutputStreamWriter(FileOutputStream(temporary), StandardCharsets.UTF_8)
                    ).use { writer ->
                        val buffer = CharArray(BUFFER_SIZE)
                        var firstCharacter = true
                        var pendingCarriageReturn = false

                        fun writeCharacter(character: Char) {
                            writer.write(character.code)
                            charactersWritten += 1
                        }

                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = reader.read(buffer)
                            if (count < 0) break
                            charactersRead += count

                            for (index in 0 until count) {
                                val character = buffer[index]
                                if (firstCharacter) {
                                    firstCharacter = false
                                    if (character == '\uFEFF') continue
                                }
                                if (character == '\u0000') {
                                    throw TextExtractionRejectedException(
                                        "The selected file is not plain UTF-8 text."
                                    )
                                }

                                if (pendingCarriageReturn) {
                                    writeCharacter('\n')
                                    pendingCarriageReturn = false
                                    if (character == '\n') continue
                                }

                                if (character == '\r') {
                                    pendingCarriageReturn = true
                                } else {
                                    writeCharacter(character)
                                }
                            }

                            if (charactersRead - lastProgressAt >= PROGRESS_INTERVAL_CHARS) {
                                // Count bytes consumed by the UTF-8 decoder. Character counts
                                // under-report progress for multi-byte text.
                                val bytesRead = input.channel.position()
                                val progress = (bytesRead.toDouble() / sourceBytes.toDouble())
                                    .coerceIn(0.0, 0.95)
                                onProgress(progress)
                                lastProgressAt = charactersRead
                            }
                        }

                        if (pendingCarriageReturn) writeCharacter('\n')
                        writer.flush()
                    }
                }
            }

            if (charactersWritten == 0L) {
                throw TextExtractionRejectedException("The document contains no text.")
            }

            try {
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (unsupported: AtomicMoveNotSupportedException) {
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }

            ExtractedDocumentText(
                bytesWritten = destination.length(),
                charactersWritten = charactersWritten
            )
        } catch (error: CharacterCodingException) {
            throw TextExtractionRejectedException(
                "The selected file is not valid UTF-8 text."
            )
        } finally {
            temporary.delete()
        }
    }

    companion object {
        private const val MAX_SOURCE_BYTES = 100L * 1024L * 1024L
        private const val BUFFER_SIZE = 8192
        private const val PROGRESS_INTERVAL_CHARS = 512L * 1024L
    }
}

class PdfDocumentTextExtractor(private val resumeIncomplete: Boolean = false) : DocumentTextExtractor {
    override suspend fun extract(
        source: File,
        destination: File,
        onProgress: suspend (Double) -> Unit
    ): ExtractedDocumentText = withContext(Dispatchers.IO) {
        if (!source.isFile || source.length() <= 0L) {
            throw TextExtractionRejectedException("The private PDF file is unavailable.")
        }
        if (source.length() > MAX_SOURCE_BYTES) {
            throw TextExtractionRejectedException(
                "PDF files larger than 100 MB are not extracted on this device."
            )
        }

        val parent = destination.parentFile
            ?: throw IOException("The private extraction destination is invalid.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create the private extraction directory.")
        }
        val temporary = File(parent, destination.name + ".tmp")
        val earlyPreview = ExtractedTextStore.earlyFileFor(destination)
        ExtractedTextStore.clearEarlyPreview(destination)
        val descriptor = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        var checkpointSaved = false
        var keepForRetry = false

        try {
            descriptor.use { fileDescriptor ->
                val document = openDocument(fileDescriptor)
                document.use { pdf ->
                    val pageCount = pdf.getPageCount()
                    if (pageCount <= 0) {
                        throw TextExtractionRejectedException("The PDF contains no pages.")
                    }

                    val checkpoint = if (resumeIncomplete) PdfExtractionCheckpoint(source, destination, pageCount) else null
                    val restored = checkpoint?.restore()
                    checkpointSaved = restored != null
                    if (checkpoint != null && restored == null) PdfExtractionCheckpoint.clear(destination)
                    var charactersWritten = restored?.characters ?: 0L
                    var hasSelectableText = restored?.readable ?: false
                    val earlyText = StringBuilder(restored?.preview.orEmpty())
                    var earlyPages = restored?.previewPages ?: 0
                    if (earlyText.isNotEmpty()) {
                        try { ExtractedTextStore.publishEarlyPreview(earlyPreview, earlyText.toString()) }
                        catch (_: IOException) { /* Full extraction remains available. */ }
                    }
                    val startPage = restored?.nextPage ?: 0
                    if (startPage > 0) {
                        onProgress((startPage.toDouble() / pageCount).coerceIn(0.0, 0.95))
                    }
                    FileOutputStream(temporary, restored != null).use { output ->
                        BufferedWriter(OutputStreamWriter(output, StandardCharsets.UTF_8)).use { writer ->
                            for (pageIndex in startPage until pageCount) {
                                currentCoroutineContext().ensureActive()
                                val pageHeader = "----- Page ${pageIndex + 1} -----\n"
                                val pageText = pdf.openPage(pageIndex).use { page ->
                                    page.openTextPage().use { textPage ->
                                        val characterCount = textPage.textPageCountChars()
                                        if (characterCount < 0 ||
                                            characterCount > MAX_PAGE_CHARACTERS
                                        ) {
                                            throw TextExtractionRejectedException(
                                                "The PDF page contains too much text to extract safely."
                                            )
                                        }
                                        if (characterCount == 0) {
                                            ""
                                        } else {
                                            textPage.textPageGetText(0, characterCount)
                                                ?.replace("\u0000", "")
                                                ?: throw TextExtractionRejectedException(
                                                    "Text could not be read from PDF page ${pageIndex + 1}."
                                                )
                                        }
                                    }
                                }
                                currentCoroutineContext().ensureActive()

                                val pageSeparator = if (pageIndex < pageCount - 1) "\n\n" else ""
                                val pageCharacters = pageHeader.length.toLong() +
                                    pageText.length + pageSeparator.length
                                if (charactersWritten + pageCharacters > MAX_EXTRACTED_TEXT_CHARACTERS) {
                                    throw TextExtractionRejectedException(
                                        "The PDF contains too much text to extract safely."
                                    )
                                }

                                writer.write(pageHeader)
                                writer.write(pageText)
                                writer.write(pageSeparator)
                                charactersWritten += pageCharacters
                                hasSelectableText = hasSelectableText ||
                                    pageText.any { !it.isWhitespace() }
                                // Publish bounded excerpts of completed readable pages immediately.
                                // The full source stays private and atomic; only the preparation UI
                                // reads this preview, never the lexical or semantic index.
                                if (earlyPages < 5 && pageText.any { !it.isWhitespace() }) {
                                    val excerpt = pageText.take(8_000).trim()
                                    if (excerpt.isNotBlank()) {
                                        earlyText.append(pageHeader).append(excerpt).append("\n\n")
                                        currentCoroutineContext().ensureActive()
                                        try {
                                            ExtractedTextStore.publishEarlyPreview(earlyPreview, earlyText.toString())
                                        } catch (_: IOException) {
                                            // Optional preview failure must not discard the full extraction.
                                        }
                                        earlyPages++
                                    }
                                }
                                val nextPage = pageIndex + 1
                                // Batch durable checkpoints to avoid syncing the disk on every page.
                                if (checkpoint != null && (nextPage % PdfExtractionCheckpoint.PAGE_INTERVAL == 0 || nextPage == pageCount)) {
                                    currentCoroutineContext().ensureActive()
                                    writer.flush()
                                    if (temporary.length() > MAX_EXTRACTED_BYTES) {
                                        throw TextExtractionRejectedException("Extracted PDF text exceeds the 100 MiB search limit.")
                                    }
                                    output.fd.sync()
                                    checkpoint.save(PdfExtractionCheckpoint.State(nextPage, temporary.length(),
                                        charactersWritten, hasSelectableText, earlyText.toString(), earlyPages))
                                    checkpointSaved = true
                                }
                                onProgress(
                                    (nextPage.toDouble() / pageCount).coerceIn(0.0, 0.95)
                                )
                            }
                            writer.flush()
                        }
                    }

                    if (temporary.length() > MAX_EXTRACTED_BYTES) {
                        throw TextExtractionRejectedException("Extracted PDF text exceeds the 100 MiB search limit.")
                    }
                    if (!hasSelectableText) {
                        throw TextExtractionRejectedException(
                            "This PDF has no selectable text. OCR is not yet available."
                        )
                    }
                    currentCoroutineContext().ensureActive()
                    if (checkpoint != null && !checkpoint.sourceCurrent()) {
                        throw TextExtractionRejectedException("The private PDF changed during extraction.")
                    }

                    try {
                        Files.move(
                            temporary.toPath(),
                            destination.toPath(),
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING
                        )
                    } catch (unsupported: AtomicMoveNotSupportedException) {
                        Files.move(
                            temporary.toPath(),
                            destination.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                    }

                    ExtractedDocumentText(
                        bytesWritten = destination.length(),
                        charactersWritten = charactersWritten
                    )
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            keepForRetry = resumeIncomplete && checkpointSaved
            throw cancelled
        } catch (error: IOException) {
            keepForRetry = resumeIncomplete && checkpointSaved
            throw error
        } finally {
            if (!keepForRetry || !source.isFile) {
                if (resumeIncomplete) PdfExtractionCheckpoint.clear(destination) else temporary.delete()
            }
            ExtractedTextStore.clearEarlyPreview(destination)
        }
    }

    private suspend fun openDocument(descriptor: ParcelFileDescriptor) = try {
        PdfiumCoreKt(Dispatchers.IO).newDocument(descriptor)
    } catch (error: PdfPasswordException) {
        throw TextExtractionRejectedException(
            "This PDF is password-protected and cannot be extracted.",
            error
        )
    } catch (error: IOException) {
        throw TextExtractionRejectedException("This PDF is malformed or unreadable.", error)
    } catch (error: IllegalArgumentException) {
        throw TextExtractionRejectedException("This PDF is malformed or unreadable.", error)
    }

    companion object {
        private const val MAX_SOURCE_BYTES = 100L * 1024L * 1024L
        private const val MAX_PAGE_CHARACTERS = 2L * 1024L * 1024L
        private const val MAX_EXTRACTED_TEXT_CHARACTERS = 100L * 1024L * 1024L
        private const val MAX_EXTRACTED_BYTES = 100L * 1024L * 1024L
    }
}

class TextExtractionRejectedException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

object ExtractedTextStore {
    fun fileFor(filesDir: File, documentId: String): File =
        File(File(filesDir, "extracted"), "$documentId.txt")

    internal fun earlyFileFor(destination: File): File =
        File(destination.parentFile, destination.name + ".early")

    internal fun clearEarlyPreview(destination: File) {
        val preview = earlyFileFor(destination)
        preview.delete()
        File(preview.parentFile, preview.name + ".tmp").delete()
    }

    internal fun publishEarlyPreview(preview: File, text: String) {
        val temporary = File(preview.parentFile, preview.name + ".tmp")
        try {
            temporary.writeText(text, Charsets.UTF_8)
            // An unsupported atomic move leaves the previous snapshot intact.
            Files.move(temporary.toPath(), preview.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }
}
