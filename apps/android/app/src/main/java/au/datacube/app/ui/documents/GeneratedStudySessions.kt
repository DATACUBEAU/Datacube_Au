package au.datacube.app.ui.documents

import android.content.Context
import au.datacube.app.work.AuBackgroundWork
import au.datacube.app.notifications.LocalNotificationService
import au.datacube.app.notifications.TaskDestination
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import au.datacube.app.data.ExtractedTextStore
import au.datacube.app.data.PdfDocumentTextExtractor
import au.datacube.app.data.PlainTextDocumentExtractor
import au.datacube.app.models.ActiveLocalChatModel
import au.datacube.app.data.rag.LocalGenerativeEngine
import au.datacube.app.data.rag.SequentialDocumentDigest
import au.datacube.app.data.rag.LocalPassageIndex
import au.datacube.app.data.rag.ModelOutputCleaner
import au.datacube.app.data.rag.RagEvidence
import au.datacube.app.data.rag.RagTextChunker
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.os.SystemClock

enum class GeneratedStudyMode { NOTES, REVISION, PRACTICE }

internal fun GeneratedStudyMode.destination(documentId: String): String =
    TaskDestination.document(documentId, when (this) {
        GeneratedStudyMode.NOTES -> 1
        GeneratedStudyMode.REVISION -> 2
        GeneratedStudyMode.PRACTICE -> 3
    })

internal data class GeneratedPracticeQuestion(
    val prompt: String, val modelAnswer: String, val reference: String,
    val page: Int?, val topic: String
)

internal object GeneratedPracticeParser {
    // Horizontal whitespace only: a missing value must never consume the
    // next labelled field (or a later question's answer).
    private val fieldLine = Regex("""(?i)^[ \t]*(QUESTION|ANSWER|SOURCE|TOPIC):[ \t]*(.*)$""")
    private val sourceNumber = Regex("""(?:([1-9][0-9]*)|\[([1-9][0-9]*)])""")

    fun parse(raw: String, evidence: List<SourceSnippet>): List<GeneratedPracticeQuestion> {
        val result = mutableListOf<GeneratedPracticeQuestion>()
        var fields = linkedMapOf<String, String>()
        var invalid = false

        fun finish() {
            if (!invalid) {
                val prompt = fields["QUESTION"].orEmpty()
                val answer = fields["ANSWER"].orEmpty()
                val sourceMatch = sourceNumber.matchEntire(fields["SOURCE"].orEmpty())
                val index = sourceMatch?.let { it.groupValues[1].ifBlank { it.groupValues[2] }.toIntOrNull() }
                val source = index?.let { evidence.getOrNull(it - 1) }
                if (prompt.isNotBlank() && answer.isNotBlank() && source != null && source.text.isNotBlank()) {
                    result += GeneratedPracticeQuestion(prompt.take(500), answer.take(1800), source.text,
                        source.page, fields["TOPIC"].orEmpty().take(100).ifBlank { "Practice" })
                }
            }
            fields = linkedMapOf()
            invalid = false
        }

        for (line in raw.lineSequence()) {
            val match = fieldLine.matchEntire(line)
            if (match == null) {
                // Keep only explicit, single-line structured fields.
                if (fields.isNotEmpty() && line.isNotBlank()) invalid = true
                continue
            }
            val name = match.groupValues[1].uppercase(java.util.Locale.ROOT)
            if (name == "QUESTION") finish()
            if (name != "QUESTION" && "QUESTION" !in fields) continue
            if (fields.put(name, match.groupValues[2].trim()) != null) invalid = true
        }
        finish()
        return result.distinctBy { it.prompt.lowercase(java.util.Locale.ROOT) }.take(15)
    }
}

/** Distinct temporary input and output paths, including for TXT sources. */
internal fun studyReferenceFiles(directory: File, id: String, extension: String): Pair<File, File> =
    File(directory, "$id.input.$extension") to File(directory, "$id.extracted.txt")

internal data class GeneratedStudySection(val topic: String, val details: String)

/** Only represent sections actually emitted by AU; no fabricated concepts. */
internal object GeneratedStudySectionParser {
    private val topicLine = Regex("""(?i)^[ \t]*(?:#{1,3}[ \t]*)?TOPIC:[ \t]*(\S[^\r\n]*?)[ \t]*$""")

    /** Only explicit, nonempty TOPIC lines become fallback concept-map nodes.
     * Inspect each line independently so a missing title never consumes prose. */
    fun fallbackTopics(text: String): List<String> =
        text.lineSequence().mapNotNull { topicLine.matchEntire(it)?.groupValues?.get(1) }
            .map { it.replace('|', ' ').replace('*', ' ').trim().take(65) }
            .filter { it.isNotBlank() }.distinct().take(4).toList()

    fun parse(text: String): List<GeneratedStudySection> {
        if (text.isBlank()) return emptyList()
        val marker = Regex("""(?im)^(?:#{1,3}[ \t]*)?(?:TOPIC|PRIORITY):[ \t]*(\S[^\r\n]*?)[ \t]*$""")
        val matches = marker.findAll(text).toList()
        if (matches.isEmpty()) {
            return text.split(Regex("""\n\s*\n"""))
                .map { it.trim() }.filter { it.isNotEmpty() }
                .take(12).mapIndexed { index, paragraph ->
                    GeneratedStudySection(
                        "Section ${index + 1}",
                        paragraph.take(1_800)
                    )
                }
        }
        return matches.take(12).mapIndexed { index, match ->
            val nextStart = matches.getOrNull(index + 1)?.range?.first ?: text.length
            GeneratedStudySection(
                topic = match.groupValues[1].trim().take(110),
                details = text.substring(match.range.last + 1, nextStart).trim().take(2_400)
            )
        }
    }
}

class GeneratedStudySession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var generation: Job? = null
    private var restored = false
    private var disposed = false
    var restoring by mutableStateOf(false)
        private set
    var response by mutableStateOf("")
        private set
    var processedBlocks by mutableStateOf(0)
        private set
    var working by mutableStateOf(false)
        private set
    var stage by mutableStateOf("")
        private set
    var activitySteps by mutableStateOf<List<String>>(emptyList())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    internal var sources by mutableStateOf<List<SourceSnippet>>(emptyList())
        private set
    var attachmentLabel by mutableStateOf<String?>(null)
        private set
    var attachmentText by mutableStateOf<String?>(null)
        private set
    var attaching by mutableStateOf(false)
        private set

    private fun recordStage(value: String, addToTimeline: Boolean = true) {
        stage = value
        if (addToTimeline && activitySteps.lastOrNull() != value) {
            activitySteps = (activitySteps + value).takeLast(24)
        }
    }

    fun restoreNotes(context: Context, documentId: String) {
        if (disposed || restored || restoring || working) return
        restoring = true
        val app = context.applicationContext
        scope.launch {
            try {
                val saved = PersistentStudyNotes.load(app.filesDir,documentId)
                withContext(Dispatchers.Main) {
                    if (!disposed && !working && response.isBlank() && saved != null) {
                        response = saved.text
                        sources = saved.sources
                        processedBlocks = saved.processedBlocks
                        recordStage("Saved Smart Notes")
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Unreadable or obsolete notes can be regenerated. */ }
            finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                if (!disposed) {
                    restored = true
                    restoring = false
                }
            } }
        }
    }

    fun generate(
        context: Context, documentId: String, documentName: String,
        textPreview: String, mode: GeneratedStudyMode,
        questionCount: Int = 5, questionStyle: String = "Explain",
        focus: String = "All topics", customInstruction: String = "",
        notesFirst: Boolean = true, quickNotes: Boolean = false
    ) {
        if (disposed || working || restoring || attaching) return
        if (!LocalGenerativeEngine.installed(context)) {
            error = "Select an installed AU model in Models to generate content."
            return
        }
        generation?.cancel()
        val app = context.applicationContext
        working = true
        error = null
        activitySteps = emptyList()
        recordStage("Reading document")
        response = ""
        sources = emptyList()
        processedBlocks = 0
        val attached = attachmentText
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val modelId = requireNotNull(ActiveLocalChatModel(app).selected()) { "Choose an installed AU model." }
                withContext(Dispatchers.Main) { recordStage("Checking extracted document and saved notes") }
                // A quick preview must never overwrite saved full-document notes.
                val quick = mode == GeneratedStudyMode.NOTES && quickNotes
                val sourceHash = if (mode == GeneratedStudyMode.NOTES && !quick) PersistentStudyNotes.sourceHash(app.filesDir,documentId) else null
                val sourceFile = ExtractedTextStore.fileFor(app.filesDir, documentId)
                val sequential = if (mode == GeneratedStudyMode.NOTES && !quick && sourceFile.isFile) {
                    val hash = requireNotNull(sourceHash) { "The extracted document exceeds the verified local study limit." }
                    kotlinx.coroutines.withTimeoutOrNull(180_000L) { SequentialDocumentDigest.build(app, documentId, sourceFile, hash,
                        interactive = true, expectedModelId = modelId,
                        onStage = { event -> withContext(Dispatchers.Main) { recordStage(event) } }) { count ->
                        withContext(Dispatchers.Main) {
                            processedBlocks = count
                            recordStage("Saved $count document batches · progress is resumable", addToTimeline = false)
                        }
                    }
                    } ?: error("Full scan paused after three minutes. Tap Full notes again to resume saved batches, or choose Quick notes.")
                } else null
                if (sequential == null) withContext(Dispatchers.Main) { recordStage("Retrieving relevant source passages") }
                val excerpts = if (sequential != null) emptyList() else if (quick) {
                    // Bounded random reads avoid waiting for an entire book to be indexed.
                    au.datacube.app.audio.PodcastSourceSampler.sample(sourceFile, documentId, textPreview)
                        .map { SourceSnippet(it.text, it.page) }.ifEmpty {
                            RagTextChunker(maxChunks = 8).chunk(documentId, textPreview.take(24000))
                                .map { SourceSnippet(it.text, it.page) }
                        }
                } else runCatching {
                    val index = LocalPassageIndex(app)
                    try {
                        val source = ExtractedTextStore.fileFor(app.filesDir, documentId)
                        index.overview(documentId, source, limit = 10).map { passage ->
                            SourceSnippet(passage.text, passage.page)
                        }
                    } finally {
                        index.close()
                    }
                }.getOrElse { if (it is CancellationException) throw it; emptyList() }.ifEmpty {
                    val previewChunks = RagTextChunker(maxChunks = 40)
                        .chunk(documentId, textPreview.take(240_000))
                    StudyGenerationPrompt.spreadAcross(previewChunks, count = 10)
                        .map { SourceSnippet(it.text, it.page) }
                }
                require(sequential != null || excerpts.isNotEmpty()) {
                    "No readable evidence is available yet. Finish document processing first."
                }
                val prepared = if (sequential != null) StudyGenerationPrompt.notesFromDigest(
                    documentName, sequential.text, customInstruction
                ) else StudyGenerationPrompt.prepare(
                    documentName, mode,
                    excerpts.map { RagEvidence(it.text, it.page) },
                    attached, questionCount, questionStyle, focus, customInstruction, quickNotes = quick
                )
                withContext(Dispatchers.Main) {
                    // These are exactly the passages supplied to AU, not a larger
                    // list that might incorrectly imply model-visible citations.
                    sources = prepared.evidence.map { SourceSnippet(it.text, it.page) }
                    processedBlocks = sequential?.blocks ?: 0
                    recordStage("Preparing source-grounded study prompt")
                }
                val answer = StringBuilder()
                suspend fun generateStage(prompt: String, label: String, tokenBudget: Int): String {
                    val output = StringBuilder()
                    var last = 0L
                    withContext(Dispatchers.Main) { recordStage(label) }
                    LocalGenerativeEngine.generate(app, prompt, studyTask = true, studyVisuals = false,
                        studyOutputTokens = tokenBudget, interactiveStudy = true, expectedStudyModel = modelId,
                        onStage = { event -> withContext(Dispatchers.Main) { recordStage(event) } }) { chunk ->
                        check(output.length + chunk.length <= 24_000) { "Study output is too long. Request a smaller study set." }
                        output.append(chunk)
                        val now = SystemClock.elapsedRealtime()
                        if (now - last >= 120) {
                            val shown = ModelOutputCleaner.streamingVisible(output.toString(), prepared.evidence.size)
                            withContext(Dispatchers.Main) {
                                response = if (mode == GeneratedStudyMode.NOTES && answer.isNotBlank()) {
                                    if (label.contains("Diagram")) {
                                        if (notesFirst) answer.toString().trim() + "\n\n" + shown else shown + "\n\n" + answer.toString().trim()
                                    } else {
                                        if (notesFirst) shown + "\n\n" + answer.toString().trim() else answer.toString().trim() + "\n\n" + shown
                                    }
                                } else shown
                                recordStage(if (shown.isBlank()) "Receiving model output · waiting for readable content"
                                    else "$label · ${shown.length} characters", addToTimeline = false)
                            }
                            last = now
                        }
                    }
                    return ModelOutputCleaner.streamingVisible(output.toString(), prepared.evidence.size, final = true).trim()
                }

                var complete: String
                if (mode == GeneratedStudyMode.NOTES) {
                    val sourceForDiagram = sequential?.text ?: prepared.evidence.joinToString("\n\n") { it.text }
                    val diagramPrompt = StudyGenerationPrompt.diagramFromSource(documentName, sourceForDiagram)
                    val diagramFirst = if (notesFirst || quick) "" else generateStage(diagramPrompt, "Generating diagram", 650)
                    if (diagramFirst.isNotBlank()) {
                        answer.append(diagramFirst)
                        withContext(Dispatchers.Main) {
                            response = diagramFirst
                            recordStage("Diagram ready · preparing Notes")
                        }
                    }
                    val notes = if (quick) kotlinx.coroutines.withTimeoutOrNull(180_000L) {
                        generateStage(prepared.text, "Writing quick notes from selected passages", 480)
                    } ?: error("Quick notes reached three minutes. Try a smaller model or a shorter selection.") else generateStage(prepared.text, "Generating study notes", 1500)
                    check(notes.isNotBlank()) { "AU did not produce readable study notes." }
                    if (notesFirst) answer.append(notes)
                    withContext(Dispatchers.Main) {
                        response = if (notesFirst) notes else answer.toString().trim() + "\n\n" + notes
                        recordStage(if (quick) "Preparing a topic map" else "Checking and saving Notes before Diagram")
                    }
                    check(GeneratedStudySectionParser.parse(notes).isNotEmpty()) {
                        "AU did not produce readable study-note sections."
                    }
                    if (sourceHash != null) {
                        PersistentStudyNotes.save(app.filesDir, documentId, sourceHash, notes,
                            prepared.evidence.map { SourceSnippet(it.text, it.page) }, sequential?.blocks ?: 0)
                    }
                    val diagram = if (quick) "" else if (notesFirst) generateStage(diagramPrompt, "Generating diagram", 650) else diagramFirst
                    val treeBlock = Regex("""(?s)\[TREE][^\n]*\n.*?\[/TREE]""").find(diagram)?.value
                        ?.takeIf { raw -> au.datacube.app.ui.common.AuResponseParser.parse(raw).any { it is au.datacube.app.ui.common.AuResponseBlock.Tree } }
                    complete = notes + (treeBlock?.let { "\n\n$it" } ?: "")
                    withContext(Dispatchers.Main) { response = complete; recordStage("Checking generated study content") }
                } else {
                    complete = generateStage(prepared.text, when (mode) {
                        GeneratedStudyMode.PRACTICE -> "Generating practice questions"
                        else -> "Generating revision forecast"
                    }, when (mode) { GeneratedStudyMode.REVISION -> 1800; GeneratedStudyMode.PRACTICE -> 3072; else -> 1500 })
                    check(complete.isNotBlank()) { "AU did not produce readable study content." }
                    withContext(Dispatchers.Main) { response = complete; recordStage("Checking generated study content") }
                }
                if (mode == GeneratedStudyMode.NOTES) {
                    withContext(Dispatchers.Main) { recordStage("Validating the concept map") }
                    val blocks = au.datacube.app.ui.common.AuResponseParser.parse(complete)
                    val hasConceptMap = blocks.any { it is au.datacube.app.ui.common.AuResponseBlock.Tree ||
                        it is au.datacube.app.ui.common.AuResponseBlock.Workflow }
                    if (!hasConceptMap) {
                        val topics = GeneratedStudySectionParser.fallbackTopics(complete).ifEmpty {
                            // Only use actual headings when the model omitted TOPIC markers.
                            complete.lineSequence().mapNotNull { line ->
                                Regex("""^#{1,3}\s+([^#\[\]|<>]{2,64})$""")
                                    .matchEntire(line.trim())?.groupValues?.get(1)?.trim()
                            }.distinct().take(4).toList()
                        }
                        if (topics.isNotEmpty()) {
                            val root = documentName.replace('|', ' ').replace('\n', ' ').replace('\r', ' ').trim().take(64).ifBlank { "Study notes" }
                            val tree = buildString {
                                appendLine("[TREE] Study topics")
                                appendLine("1 | 0 | $root |")
                                topics.map { it.take(64) }.distinctBy { it.lowercase() }.filterNot { it.equals(root, true) }.forEachIndexed { index, topic -> appendLine("${index + 2} | 1 | $topic | Topic") }
                                append("[/TREE]")
                            }
                            if (complete.length + tree.length + 2 <= 12_000 && au.datacube.app.ui.common.AuResponseParser.parse(tree).any {
                                it is au.datacube.app.ui.common.AuResponseBlock.Tree
                            }) complete += "\n\n$tree"
                        }
                        if (!quick && au.datacube.app.ui.common.AuResponseParser.parse(complete).none {
                                it is au.datacube.app.ui.common.AuResponseBlock.Tree ||
                                    it is au.datacube.app.ui.common.AuResponseBlock.Workflow
                            }) withContext(Dispatchers.Main) {
                            error = "Notes are ready. AU couldn’t identify a diagram. Use Edit to try a more specific topic."
                        }
                    }
                }
                if (mode == GeneratedStudyMode.PRACTICE) {
                    check(GeneratedPracticeParser.parse(complete, sources).isNotEmpty()) {
                        "AU could not generate valid practice questions. Try again."
                    }
                }
                if (mode == GeneratedStudyMode.NOTES && sourceHash != null) {
                    withContext(Dispatchers.Main) { recordStage("Saving Smart Notes for offline use") }
                    PersistentStudyNotes.save(app.filesDir,documentId,sourceHash,complete,sources, sequential?.blocks ?: 0)
                }
                withContext(Dispatchers.Main) {
                    currentCoroutineContext().ensureActive()
                    publishIfActive {
                        response = complete.take(18_000)
                        recordStage("Ready")
                        LocalNotificationService(app).showAiReady("$documentId-${mode.name}", when (mode) {
                            GeneratedStudyMode.NOTES -> if (quick) "Quick notes are ready" else "Smart Notes are ready"
                            GeneratedStudyMode.REVISION -> "Revision forecast is ready"
                            GeneratedStudyMode.PRACTICE -> "Practice questions are ready"
                        }, mode.destination(documentId))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                withContext(Dispatchers.Main) {
                    currentCoroutineContext().ensureActive()
                    publishIfActive {
                        recordStage("Failed: Study generation could not be completed")
                        error = failure.message ?: "AU could not generate study content."
                        runCatching { LocalNotificationService(app).showAiReady("$documentId-${mode.name}", "Study generation needs attention. Open AU to review.", mode.destination(documentId)) }
                    }
                }
            }
        }
        generation = job
        job.invokeOnCompletion { cause ->
            scope.launch(Dispatchers.Main) {
                if (!disposed && generation === job) {
                    if (cause is CancellationException) recordStage("Stopped")
                    working = false
                    generation = null
                }
            }
        }
        job.start()
        AuBackgroundWork.track(app, job, "Preparing study content", mode.destination(documentId))
    }

    /** Publication and disposal are serialized on the main dispatcher. */
    @androidx.annotation.MainThread
    internal fun publishIfActive(publish: () -> Unit) {
        if (!disposed) publish()
    }

    fun stop() {
        val job = generation ?: return
        if (job.isActive) {
            recordStage("Stopping…")
            job.cancel()
        }
    }

    /** Permanent disposal is distinct from stopping an answer. All child jobs,
     * including restore and attachment extraction, belong to this session.
     * Called from the UI/session owner when the document or account leaves. */
    internal fun dispose() {
        if (disposed) return
        disposed = true
        scope.cancel()
        generation = null
        response = ""
        sources = emptyList()
        processedBlocks = 0
        attachmentLabel = null
        attachmentText = null
        error = null
        recordStage("")
        activitySteps = emptyList()
        working = false
        restoring = false
        attaching = false
    }

    /** Optional PDF/TXT/MD attachment, chosen explicitly by the user. */
    fun attach(context: Context, uri: Uri) {
        if (disposed || attaching || working) return
        attaching = true
        error = null
        scope.launch {
            val app = context.applicationContext
            val workDir = File(app.cacheDir, "study-references")
            val id = UUID.randomUUID().toString()
            var original: File? = null
            var extracted: File? = null
            try {
                require(uri.scheme == "content") { "Use Android's file picker to attach a document." }
                val label = app.contentResolver.query(
                    uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: "Additional reference"
                val extension = label.substringAfterLast('.', "").lowercase()
                require(extension in setOf("pdf", "txt", "md")) {
                    "Only PDF, TXT and Markdown reference files are supported."
                }
                check(workDir.isDirectory || workDir.mkdirs())
                val (inputFile, extractedFile) = studyReferenceFiles(workDir, id, extension)
                original = inputFile
                extracted = extractedFile
                val maxBytes = if (extension == "pdf") 30L * 1024 * 1024
                    else 20L * 1024 * 1024
                val input = app.contentResolver.openInputStream(uri)
                    ?: error("Could not open attached reference.")
                var copied = 0L
                input.use { source ->
                    original!!.outputStream().buffered().use { output ->
                        val chunk = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = source.read(chunk)
                            if (count < 0) break
                            copied += count
                            require(copied <= maxBytes) { "The reference file is too large." }
                            output.write(chunk, 0, count)
                        }
                    }
                }
                require(copied > 0) { "The reference file is empty." }
                val extractor = if (extension == "pdf")
                    PdfDocumentTextExtractor() else PlainTextDocumentExtractor()
                extractor.extract(original!!, extracted!!) { }
                val chars = CharArray(20_000)
                val read = extracted!!.bufferedReader().use { reader ->
                    var total = 0
                    while (total < chars.size) {
                        currentCoroutineContext().ensureActive()
                        val count = reader.read(chars, total, chars.size - total)
                        if (count < 0) break
                        total += count
                    }
                    total
                }
                require(read > 40 && String(chars, 0, read).isNotBlank()) { "The attachment has too little readable text." }
                withContext(Dispatchers.Main) {
                    if (!disposed) {
                        attachmentLabel = label.take(90)
                        attachmentText = String(chars, 0, read)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                withContext(Dispatchers.Main) {
                    if (!disposed) error = failure.message ?: "Could not read the additional reference."
                }
            } finally {
                original?.delete()
                extracted?.delete()
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                    if (!disposed) attaching = false
                }
            }
        }
    }
    fun removeAttachment() {
        if (disposed || working || attaching) return
        attachmentText = null
        attachmentLabel = null
    }
}

/** Session state survives switching between tools while the Android process remains alive. */
object GeneratedStudySessions {
    private val active = linkedMapOf<String, GeneratedStudySession>()
    @Synchronized fun get(documentId: String, mode: GeneratedStudyMode): GeneratedStudySession {
        val key = "$documentId:${mode.name}"
        return active.getOrPut(key) { GeneratedStudySession() }
    }
    @Synchronized fun releaseAll() {
        active.values.forEach { it.dispose() }
        active.clear()
    }
    @Synchronized fun clear(documentId: String) {
        active.keys.filter { it.startsWith("$documentId:") }.forEach { key ->
            active.remove(key)?.dispose()
        }
    }
}
