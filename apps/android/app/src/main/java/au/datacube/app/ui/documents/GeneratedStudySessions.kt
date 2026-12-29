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
    val page: Int?, val topic: String, val options: List<String> = emptyList()
)

internal object GeneratedPracticeParser {
    fun parse(raw: String, evidence: List<SourceSnippet>): List<GeneratedPracticeQuestion> =
        StudyFormat.records(raw, evidence.size).mapNotNull { item ->
            val source = evidence[item.getValue("SOURCE").toInt() - 1]
            if (source.text.isBlank()) return@mapNotNull null
            GeneratedPracticeQuestion(item.getValue("QUESTION").take(500), item.getValue("ANSWER").take(1800),
                source.text, source.page, item["TOPIC"].orEmpty().take(100).ifBlank { "Practice" })
        }

    fun fromPassages(evidence: List<SourceSnippet>, count: Int, focus: String, style: String): List<GeneratedPracticeQuestion> {
        return ChoicePractice.written(evidence, count, focus)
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

    fun parse(text: String): List<GeneratedStudySection> =
        StudyFormat.sections(text).map { GeneratedStudySection(it[0], it[1]) }
}

/** Scoped to the open document. Never serialize private answers into saved activity state. */
internal class PracticeProgress(val durationSeconds: Long = 0L, private val now: () -> Long = { SystemClock.elapsedRealtime() }) {
    val flagged = mutableStateOf(emptySet<Int>())
    private val startedAt = now()
    fun elapsed() = ((now() - startedAt) / 1000L).coerceAtLeast(0L)
    fun expired() = durationSeconds > 0 && elapsed() >= durationSeconds
    fun submitIfDue() {
        if (expired() && !completed.value) {
            finish()
            started.value = true
        }
    }
    fun finish() {
        if (completed.value) return
        elapsedAtFinish.value = if (expired()) durationSeconds else elapsed()
        completed.value = true
    }
    fun choose(index: Int, answer: String?) {
        submitIfDue()
        if (!completed.value) answers.value = if (answer == null) answers.value - index else answers.value + (index to answer)
    }
    val elapsedAtFinish = mutableStateOf(0L)
    val started = mutableStateOf(true)
    val currentIndex = mutableStateOf(0)
    val answers = mutableStateOf<Map<Int, String>>(emptyMap())
    val showReference = mutableStateOf(false)
    val completed = mutableStateOf(false)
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
    internal var forecast by mutableStateOf<List<ExamTopic>>(emptyList())
        private set
    internal var papers by mutableStateOf<List<ExamPaper>>(emptyList())
        private set

    internal var savedPaperNames by mutableStateOf<List<String>>(emptyList())
        private set
    internal var forecastNotice by mutableStateOf<String?>(null)
        private set
    private var openedForecast = false

    internal fun restoreForecast(context: Context, id: String) {
        if (disposed || openedForecast || restoring || working || attaching || papers.isNotEmpty()) return
        openedForecast = true
        restoring = true
        val root = context.filesDir
        scope.launch {
            try {
                val saved = PersistentStudyNotes.loadForecast(root,id) ?: return@launch
                withContext(Dispatchers.Main) {
                    publishIfActive {
                        forecast = saved.first
                        savedPaperNames = saved.second
                        forecastNotice = if (savedPaperNames.isEmpty()) "Saved prediction"
                            else "Saved prediction · Reattach papers to run a new comparison."
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* A corrupt cache does not prevent a new prediction. */ }
            finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                    if (!disposed) restoring = false
                }
            }
        }
    }

    internal fun removePaper(paper: ExamPaper) {
        if (disposed || working || attaching) return
        papers = papers - paper
        forecast = emptyList()
        error = null
    }

    internal fun predict(context: Context, documentId: String, preview: String) {
        if (disposed || working || attaching || restoring) return
        val app = context.applicationContext
        val references = papers
        working = true
        error = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val file = ExtractedTextStore.fileFor(app.filesDir, documentId)
                val hash = PersistentStudyNotes.sourceHash(app.filesDir, documentId)
                val ranked = ExamMaterial.scan(file, preview, references)
                val cached = if (ranked.isEmpty() || hash == null) false else try {
                    PersistentStudyNotes.saveForecast(app.filesDir, documentId, hash, ranked, references.map { it.name })
                    true
                } catch (cancelled: CancellationException) { throw cancelled }
                  catch (_: java.io.IOException) { false }
                withContext(Dispatchers.Main) {
                    publishIfActive {
                        forecast = ranked
                        savedPaperNames = emptyList()
                        forecastNotice = when {
                            ranked.isEmpty() -> null
                            !file.isFile -> "Based on the document preview."
                            !cached -> "Available in this session only."
                            else -> null
                        }
                        if (ranked.isEmpty()) error = "No clear exam topics found. Try notes with definitions or principles."
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                withContext(Dispatchers.Main) { publishIfActive { error = "Could not read the notes. Try again." } }
            }
        }
        generation = job
        job.invokeOnCompletion {
            scope.launch(Dispatchers.Main) {
                if (!disposed && generation === job) {
                    working = false
                    generation = null
                }
            }
        }
        job.start()
        AuBackgroundWork.track(app, job, "Preparing prediction", GeneratedStudyMode.REVISION.destination(documentId))
    }

    internal var practiceSet by mutableStateOf<List<GeneratedPracticeQuestion>>(emptyList())
        private set
    internal var practiceProgress by mutableStateOf(PracticeProgress())
        private set
    internal var previewNotice by mutableStateOf<String?>(null)
        private set
    private var deadlineJob: Job? = null
    internal fun review(questions: List<GeneratedPracticeQuestion>, minutes: Int = 0) {
        if (disposed || working || questions.isEmpty()) return
        error = null
        practiceSet = questions
        deadlineJob?.cancel()
        val attempt = PracticeProgress(minutes * 60L)
        practiceProgress = attempt
        if (minutes > 0) deadlineJob = scope.launch(Dispatchers.Main) {
            while (practiceProgress === attempt && !attempt.completed.value) {
                if (attempt.expired()) {
                    attempt.submitIfDue()
                    break
                }
                kotlinx.coroutines.delay(1000L)
            }
        }
    }
    internal var finishedNotes by mutableStateOf("")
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

    internal var notebook by mutableStateOf<SmartNotebook?>(null)
        private set
    internal var showingBook by mutableStateOf(false)
    private var savedDigest by mutableStateOf<PersistentStudyNotes.Saved?>(null)
    internal val hasDigest get() = savedDigest != null
    internal fun openDigest() {
        if (working || restoring || disposed) return
        val saved = savedDigest ?: return
        response = saved.text
        sources = saved.sources
        processedBlocks = saved.processedBlocks
        previewNotice = null
        showingBook = false
        error = null
    }

    fun restoreNotes(context: Context, documentId: String) {
        if (disposed || restored || restoring || working) return
        restoring = true
        val app = context.applicationContext
        scope.launch {
            try {
                val saved = try { PersistentStudyNotes.load(app.filesDir, documentId) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { null }
                val book = PersistentStudyNotes.loadBook(app.filesDir, documentId, saved?.sourceHash)
                withContext(Dispatchers.Main) {
                    if (!disposed) savedDigest = saved
                    if (!disposed && !working && response.isBlank() && book != null) {
                        notebook = book
                        showingBook = true
                        response = book.chapters.last().text
                        recordStage("Saved notebook")
                    } else if (!disposed && !working && response.isBlank() && saved != null) {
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

    private suspend fun writeNotebook(
        app: Context, id: String, model: String, depth: NoteDepth, focus: String, resume: SmartNotebook?
    ) {
        val source = ExtractedTextStore.fileFor(app.filesDir, id)
        val hash = requireNotNull(PersistentStudyNotes.sourceHash(app.filesDir, id)) {
            "Wait for document extraction to finish or try a smaller file."
        }
        if (resume != null) {
            check(resume.model == model) { "Select the original model to resume, or start a new notebook." }
            check(PersistentStudyNotes.loadBook(app.filesDir, id, hash) == resume) {
                "The saved notebook changed. Reopen the document."
            }
        }
        val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val memory = android.app.ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
        val compact = resume?.compact ?: (memory.lowMemory || manager?.isLowRamDevice == true ||
            memory.totalMem in 1L..4_294_967_296L)
        val plan = NotebookPlan.build(source, depth, compact, focus)
        var book = resume ?: SmartNotebook(depth, focus, model, compact, plan.groups.size, emptyList(), plan.sampled)
        check(book.total == plan.groups.size) { "The chapter plan changed. Start a new notebook." }
        for (index in book.chapters.size until book.total) {
            currentCoroutineContext().ensureActive()
            val evidence = plan.groups[index]
            val prompt = NotebookPlan.prompt(book, evidence)
            val label = "Chapter ${index + 1} of ${book.total}"
            suspend fun request(instruction: String, limit: Int): String {
                val raw = StringBuilder()
                withContext(Dispatchers.Main) { recordStage(label) }
                kotlinx.coroutines.withTimeoutOrNull(240_000L) {
                    LocalGenerativeEngine.generate(app, instruction, studyTask = true, studyVisuals = false,
                        studyOutputTokens = limit, interactiveStudy = true, expectedStudyModel = model,
                        onStage = { event -> withContext(Dispatchers.Main) {
                            recordStage("$label · $event", addToTimeline = false)
                        } }) { part ->
                        check(raw.length + part.length <= 24_000) { "Chapter too long. Try again." }
                        raw.append(part)
                    }
                    true
                } ?: error("$label timed out. Try again with a smaller model.")
                return ModelOutputCleaner.streamingVisible(raw.toString(), 0, final = true).trim()
            }
            var text = request(prompt, if (compact) 520 else 850)
            if (!NotebookPlan.complete(text) && text.isNotBlank()) {
                val more = request(prompt + "\nDraft ending (data): " + text.takeLast(1000) +
                    "\nContinue right after this ending. Output only missing content and finish with SUMMARY: and a complete sentence.", 360)
                text = NotebookPlan.append(text, more)
            }
            check(NotebookPlan.complete(text) && text.length <= 8000 &&
                GeneratedStudySectionParser.parse(text).isNotEmpty()) {
                "$label was incomplete. Retry to finish the notes."
            }
            val chapter = NoteChapter(text, evidence.mapNotNull { it.page }.distinct())
            book = book.copy(chapters = book.chapters + chapter)
            PersistentStudyNotes.saveBook(app.filesDir, id, hash, book)
            withContext(Dispatchers.Main) {
                publishIfActive {
                    notebook = book
                    showingBook = true
                    finishedNotes = text
                    response = text
                    recordStage("$label saved")
                }
            }
        }
    }

    fun generate(
        context: Context, documentId: String, documentName: String,
        textPreview: String, mode: GeneratedStudyMode,
        questionCount: Int = 5, questionStyle: String = "Explain",
        focus: String = "All topics", customInstruction: String = "",
        notesFirst: Boolean = true, quickNotes: Boolean = false,
        noteDepth: NoteDepth = NoteDepth.DIGEST, resumeBook: Boolean = false
    ) {
        if (disposed || working || restoring || attaching) return
        if (mode == GeneratedStudyMode.REVISION) {
            predict(context, documentId, textPreview)
            return
        }
        if (!LocalGenerativeEngine.installed(context)) {
            error = "Select an installed AU model in Models to generate content."
            return
        }
        generation?.cancel()
        val app = context.applicationContext
        // Keep the last coherent result, including the sources that belong to it.
        val previousBook = notebook
        val wasShowingBook = showingBook
        val resume = if (resumeBook) previousBook?.takeIf { it.unfinished } ?: return else null
        showingBook = resume != null
        val previousResponse = response
        val previousSources = sources
        val previousNotice = previewNotice
        val previousBlocks = processedBlocks
        var published = false
        fun recoverResult() {
            if (published || notebook !== previousBook) return
            showingBook = wasShowingBook
            if (previousResponse.isBlank() && finishedNotes.isNotBlank()) {
                response = finishedNotes
                return
            }
            response = previousResponse
            sources = previousSources
            previewNotice = previousNotice
            processedBlocks = previousBlocks
        }
        working = true
        error = null
        previewNotice = null
        finishedNotes = resume?.chapters?.last()?.text.orEmpty()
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
                if (mode == GeneratedStudyMode.NOTES && !quickNotes && noteDepth != NoteDepth.DIGEST &&
                    noteDepth != NoteDepth.QUICK) {
                    writeNotebook(app, documentId, modelId, resume?.depth ?: noteDepth,
                        resume?.focus ?: customInstruction.trim().take(500), resume)
                    withContext(Dispatchers.Main) {
                        publishIfActive {
                            published = true
                            recordStage("Ready")
                            runCatching { LocalNotificationService(app).showAiReady("$documentId-NOTES",
                                "Smart Notes are ready", mode.destination(documentId)) }
                        }
                    }
                    return@launch
                }
                // A quick preview must never overwrite saved full-document notes.
                val quick = mode == GeneratedStudyMode.NOTES && (quickNotes || noteDepth == NoteDepth.QUICK)
                val sourceHash = if (mode == GeneratedStudyMode.NOTES && !quick) PersistentStudyNotes.sourceHash(app.filesDir,documentId) else null
                val sourceFile = ExtractedTextStore.fileFor(app.filesDir, documentId)
                val sequential = if (mode == GeneratedStudyMode.NOTES && !quick && sourceFile.isFile) {
                    val hash = requireNotNull(sourceHash) { "The extracted document exceeds the verified local study limit." }
                    SequentialDocumentDigest.build(app, documentId, sourceFile, hash,
                        interactive = true, expectedModelId = modelId, perStepTimeoutMs = 240_000L,
                        onStage = { event -> withContext(Dispatchers.Main) { recordStage(event) } }) { count ->
                        withContext(Dispatchers.Main) {
                            processedBlocks = count
                            recordStage("Saved $count document batches · progress is resumable", addToTimeline = false)
                        }
                    }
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
                var partial = ""
                var questions = emptyList<GeneratedPracticeQuestion>()
                var notice: String? = if (quick) "Quick revision · selected passages" else null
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
                            partial = shown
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
                    suspend fun generateDiagram(): String = try {
                        kotlinx.coroutines.withTimeoutOrNull(120_000L) {
                            generateStage(diagramPrompt, "Generating diagram", 650)
                        }.orEmpty()
                    } catch (failure: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (failure is CancellationException ||
                            !failure.message.orEmpty().contains("token ids are too long", ignoreCase = true)) throw failure
                        // The note headings still support a map when the visual prompt exceeds the model window.
                        ""
                    }
                    val diagramFirst = if (notesFirst || quick) "" else generateDiagram()
                    if (diagramFirst.isNotBlank()) {
                        answer.append(diagramFirst)
                        withContext(Dispatchers.Main) {
                            response = diagramFirst
                            recordStage("Diagram ready · preparing Notes")
                        }
                    }
                    val notes = if (quick) kotlinx.coroutines.withTimeoutOrNull(120_000L) {
                        generateStage(prepared.text, "Writing quick notes from selected passages", 380)
                    } ?: run {
                        currentCoroutineContext().ensureActive()
                        val completeLines = Regex("""[.!?](?=\s|$)""").findAll(partial).lastOrNull()
                            ?.let { partial.take(it.range.last + 1) }
                            ?.takeIf { it.length > 60 && GeneratedStudySectionParser.parse(it).isNotEmpty() }
                        if (completeLines != null) {
                            notice = "Partial preview · selected passages"
                            completeLines
                        } else {
                            notice = "Extracts from selected passages"
                            prepared.evidence.mapNotNull { passage ->
                                StudyFormat.sentences(passage.text).firstOrNull()?.let { sentence ->
                                    "TOPIC: " + StudyFormat.gap(sentence).replaceFirstChar { it.uppercase() } + "\n" + sentence
                                }
                            }.distinct().joinToString("\n\n")
                        }
                    } else kotlinx.coroutines.withTimeoutOrNull(240_000L) {
                        generateStage(prepared.text, "Generating study notes", 1500)
                    } ?: error("Writing took too long. Resume Full notes to reuse saved batches.")
                    check(notes.isNotBlank()) { "AU did not produce readable study notes." }
                    if (notesFirst) answer.append(notes)
                    withContext(Dispatchers.Main) {
                        response = if (notesFirst) notes else answer.toString().trim() + "\n\n" + notes
                        recordStage(if (quick) "Preparing a topic map" else "Checking and saving Notes before Diagram")
                    }
                    check(GeneratedStudySectionParser.parse(notes).isNotEmpty()) {
                        "AU did not produce readable study-note sections."
                    }
                    withContext(Dispatchers.Main) { finishedNotes = notes }
                    if (sourceHash != null) {
                        PersistentStudyNotes.save(app.filesDir, documentId, sourceHash, notes,
                            prepared.evidence.map { SourceSnippet(it.text, it.page) }, sequential?.blocks ?: 0)
                    }
                    val diagram = when {
                        quick -> ""
                        !notesFirst -> diagramFirst
                        else -> generateDiagram()
                    }
                    val treeBlock = Regex("""(?s)\[TREE][^\n]*\n.*?\[/TREE]""").find(diagram)?.value
                        ?.takeIf { raw -> au.datacube.app.ui.common.AuResponseParser.parse(raw).any { it is au.datacube.app.ui.common.AuResponseBlock.Tree } }
                    complete = notes + (treeBlock?.let { "\n\n$it" } ?: "")
                    withContext(Dispatchers.Main) { response = complete; recordStage("Checking generated study content") }
                } else {
                    if (mode == GeneratedStudyMode.PRACTICE) {
                        val visibleSources = prepared.evidence.map { SourceSnippet(it.text, it.page) }
                        complete = try {
                            kotlinx.coroutines.withTimeoutOrNull(120_000L) {
                                generateStage(prepared.text, "Generating practice questions",
                                    (questionCount * 115).coerceIn(480, 1350))
                            } ?: partial
                        } catch (failure: Exception) {
                            if (failure is CancellationException) throw failure
                            currentCoroutineContext().ensureActive()
                            // Keep cancellation, model identity and device errors visible.
                            if (failure.message.orEmpty().let {
                                !it.contains("token ids are too long", true) && !it.contains("saved-answer limit")
                            }) throw failure
                            ""
                        }
                        currentCoroutineContext().ensureActive()
                        questions = GeneratedPracticeParser.parse(complete, visibleSources).filter(ExamMaterial::supported)
                            .take(questionCount.coerceIn(1, 15)).ifEmpty {
                                GeneratedPracticeParser.fromPassages(visibleSources, questionCount, focus, questionStyle)
                            }
                        check(questions.isNotEmpty()) {
                            "No complete passage matched. Choose All topics or try a text-searchable page."
                        }
                    } else {
                        error("Unsupported study mode")
                    }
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
                    }
                }
                if (mode == GeneratedStudyMode.NOTES && sourceHash != null) {
                    withContext(Dispatchers.Main) { recordStage("Saving Smart Notes for offline use") }
                    PersistentStudyNotes.save(app.filesDir,documentId,sourceHash,complete,sources, sequential?.blocks ?: 0)
                }
                withContext(Dispatchers.Main) {
                    currentCoroutineContext().ensureActive()
                    publishIfActive {
                        if (mode == GeneratedStudyMode.PRACTICE) {
                            practiceSet = questions
                            practiceProgress = PracticeProgress()
                        }
                        if (mode == GeneratedStudyMode.NOTES && sourceHash != null) {
                            savedDigest = PersistentStudyNotes.Saved(complete, sources, sourceHash, processedBlocks)
                        }
                        previewNotice = notice
                        response = complete.take(18_000)
                        published = true
                        recordStage("Ready")
                        runCatching { LocalNotificationService(app).showAiReady("$documentId-${mode.name}", when (mode) {
                            GeneratedStudyMode.NOTES -> if (quick) "Quick notes are ready" else "Smart Notes are ready"
                            GeneratedStudyMode.REVISION -> "Revision forecast is ready"
                            GeneratedStudyMode.PRACTICE -> "Practice questions are ready"
                        }, mode.destination(documentId)) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                withContext(Dispatchers.Main) {
                    currentCoroutineContext().ensureActive()
                    publishIfActive {
                        recoverResult()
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
                    if (cause is CancellationException && !published) { recoverResult(); recordStage("Stopped") }
                    finishedNotes = ""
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
        papers = emptyList()
        savedPaperNames = emptyList()
        forecast = emptyList()
        notebook = null
        savedDigest = null
        showingBook = false
        practiceSet = emptyList()
        practiceProgress = PracticeProgress()
        finishedNotes = ""
        previewNotice = null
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
                val chars = CharArray(500_001)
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
                require(read <= 500_000) { "Use a shorter exam paper (up to 500,000 characters)." }
                require(read > 40 && String(chars, 0, read).isNotBlank()) { "The attachment has too little readable text." }
                withContext(Dispatchers.Main) {
                    if (!disposed) {
                        val paper = ExamPaper(label.take(90), String(chars, 0, read).trim())
                        when {
                            papers.size >= 5 -> error = "Remove a paper before adding another."
                            papers.any { it.text == paper.text } -> error = "This paper is already included."
                            else -> {
                                papers = papers + paper
                                forecastNotice = null
                                savedPaperNames = emptyList()
                                forecast = emptyList()
                            }
                        }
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
