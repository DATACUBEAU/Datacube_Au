package au.datacube.app.ui.documents

import android.content.Context
import au.datacube.app.auth.AuthSessionStore
import au.datacube.app.data.ExtractedTextStore
import au.datacube.app.data.rag.*
import au.datacube.app.models.ActiveLocalChatModel
import au.datacube.app.models.VerifiedModelDownloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Connects the existing document digest/index and local model to the section
 * runner. A presentation is scoped to the open document, not collection peers. */
internal object AuPresentationSession {
    class Unavailable(message: String) : IllegalStateException(message)
    data class Snapshot(
        val owner: String,
        val title: String,
        val scope: String,
        val plan: AuPresentationPlanner.Plan,
        val completed: List<AuPresentationRuntime.SectionResult>
    )

    suspend fun generate(
        context: Context,
        documentId: String,
        documentName: String,
        accountId: String?,
        question: String,
        request: AuPresentationIntent.Request,
        onStage: suspend (String) -> Unit,
        onSnapshot: suspend (Snapshot) -> Unit
    ) = LocalComputeGate.outsideInteractiveReservation {
        val app = context.applicationContext
        val owner = accountId ?: throw Unavailable("Sign in to save presentations privately.")
        val source = ExtractedTextStore.fileFor(app.filesDir, documentId)
        val sourceHash = PersistentStudyNotes.sourceHash(app.filesDir, documentId)
            ?: throw Unavailable("No complete readable extraction is available for this document.")
        if (source.length() == 0L) throw Unavailable("This document contains no readable extracted text.")
        val bytes = source.length()
        val modified = source.lastModified()
        val modelId = requireNotNull(ActiveLocalChatModel(app).selected()) { "Choose an installed AU model." }
        val artifact = requireNotNull(VerifiedModelDownloads.find(modelId)) { "Choose a verified AU model." }
        val scope = request.scope ?: "Whole document"
        val identity = AuPresentationCheckpoint.Identity(owner, documentId, sourceHash, scope,
            modelId, artifact.sha256, request.visual, question)

        suspend fun checkCurrent() {
            currentCoroutineContext().ensureActive()
            check(AuthSessionStore(app).localUser()?.id == owner) { "The local account changed. Reopen the document." }
            check(source.isFile && source.length() == bytes && source.lastModified() == modified) {
                "The extracted document changed. Reopen it to regenerate the presentation."
            }
            check(ActiveLocalChatModel(app).selected() == modelId) {
                "The selected AU model changed. Reopen the presentation."
            }
        }

        AuPresentationCheckpoint.exclusive(app.filesDir, documentId) {
            checkCurrent()
            val evidence = if (request.wholeDocument) {
                onStage("Preparing the document digest")
                SequentialDocumentDigest.build(app, documentId, source, sourceHash,
                    interactive = true, onStage = onStage,
                    onProgress = { onStage("Saved $it document batches") }).text
            } else {
                onStage("Finding source passages for the requested scope")
                withContext(Dispatchers.IO) {
                    val index = LocalPassageIndex(app)
                    try {
                        val snapshot = index.snapshot(documentId, source)
                        if (snapshot?.sourceHash != sourceHash)
                            throw Unavailable("The document search index is not ready. Finish preparation before generating a chapter presentation.")
                        val target = requireNotNull(request.scope)
                        val chapter = Regex("""^(?:chapter|unit|section|part|lesson|appendix)\s+[\p{L}\p{N}.]+""", RegexOption.IGNORE_CASE)
                            .find(target)?.value
                        val selected = if (chapter != null) {
                            // The existing structural index tracks chapter paths.
                            // Scan in bounded pages; keep first and last passages,
                            // never silently substitute the whole document.
                            val begin = mutableListOf<IndexedPassage>()
                            val end = ArrayDeque<IndexedPassage>()
                            val heading = Regex("""(?:^| > )#{0,4}\s*""" + Regex.escape(chapter) +
                                """(?=\s|[.:]|$)""", RegexOption.IGNORE_CASE)
                            var after = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val batch = index.batchAfter(documentId, after)
                                if (batch.isEmpty()) break
                                for (row in batch) {
                                    if (heading.containsMatchIn(row.passage.sectionPath)) {
                                        if (begin.size < 4) begin += row.passage
                                        else {
                                            if (end.size == 4) end.removeFirst()
                                            end.addLast(row.passage)
                                        }
                                    }
                                }
                                after = batch.last().rowId
                            }
                            begin + end
                        } else index.search(documentId, target, source, limit = 8).sortedBy { it.ordinal }
                        if (selected.isEmpty())
                            throw Unavailable("No readable indexed evidence matched the requested scope. Try an explicit chapter heading or topic.")
                        check(index.snapshot(documentId, source) == snapshot) { "The search index changed. Try again." }
                        selected.joinToString("\n\n") { passage ->
                            val reference = passage.page?.let { "Page $it" } ?: "Passage ${passage.ordinal + 1}"
                            "$reference\n${passage.text}"
                        }
                    } finally { index.close() }
                }
            }
            checkCurrent()
            check(PersistentStudyNotes.sourceHash(app.filesDir, documentId) == sourceHash) {
                "The extracted source changed during presentation preparation."
            }
            val plan = AuPresentationPlanner.plan(evidence, request.visual, sourceComplete = request.wholeDocument)
            // The document title and scope are application-owned, not produced by the model.
            val title = documentName.take(160).ifBlank { "Document presentation" }
            var completed = AuPresentationCheckpoint.load(app.filesDir, identity, plan)
            onSnapshot(Snapshot(owner, title, scope, plan, completed))
            AuPresentationRuntime.generate(plan, completed,
                checkCurrent = { checkCurrent() },
                generateSection = { section, input ->
                    onStage("Generating section ${section.index} of ${plan.sections.size}")
                    AuPresentationRuntime.generateOnDevice(app, section, input, modelId) {
                        onStage("Section ${section.index} of ${plan.sections.size} · $it")
                    }
                },
                saveCompleted = { next ->
                    checkCurrent()
                    check(PersistentStudyNotes.sourceHash(app.filesDir, documentId) == sourceHash) {
                        "The source changed. The new section was not saved."
                    }
                    AuPresentationCheckpoint.save(app.filesDir, identity, plan, next)
                    completed = next
                    onSnapshot(Snapshot(owner, title, scope, plan, completed))
                },
                onProgress = { done, total -> onStage("Saved $done of $total presentation sections") })
        }
    }
}
