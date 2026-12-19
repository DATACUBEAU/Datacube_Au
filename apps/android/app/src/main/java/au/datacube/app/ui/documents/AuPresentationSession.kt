package au.datacube.app.ui.documents

import android.content.Context
import au.datacube.app.auth.AuthSessionStore
import au.datacube.app.data.ExtractedTextStore
import au.datacube.app.data.rag.*
import au.datacube.app.models.ActiveLocalChatModel
import au.datacube.app.models.VerifiedModelDownloads
import java.io.File
import java.security.MessageDigest
import java.security.DigestOutputStream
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
        val completed: List<AuPresentationRuntime.SectionResult>,
        val indexedScopePassages: Int? = null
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
            val heading = request.scope?.let {
                try { AuPresentationScope.heading(it) }
                catch (failure: AuPresentationScope.Unavailable) { throw Unavailable(failure.message.orEmpty()) }
            }
            var indexedScopePassages: Int? = null
            val evidence = if (request.wholeDocument) {
                onStage("Preparing the document digest")
                SequentialDocumentDigest.build(app, documentId, source, sourceHash,
                    interactive = true, expectedModelId = modelId, checkExternal = { checkCurrent() }, onStage = onStage,
                    onProgress = { onStage("Saved $it document batches") }).text
            } else if (heading != null) {
                val scoped = scopedDigest(app, documentId, source, sourceHash, identity, heading,
                    checkCurrent = { checkCurrent() }, onStage = onStage)
                indexedScopePassages = scoped.second
                scoped.first
            } else {
                onStage("Finding source passages for the requested topic")
                withContext(Dispatchers.IO) {
                    val index = LocalPassageIndex(app)
                    try {
                        val snapshot = index.snapshot(documentId, source)
                        if (snapshot == null || snapshot.sourceHash != sourceHash)
                            throw Unavailable("The document search index is not ready. Finish document preparation first.")
                        val selected = index.search(documentId, requireNotNull(request.scope), source, limit = 8).sortedBy { it.ordinal }
                        if (selected.isEmpty())
                            throw Unavailable("No readable indexed evidence matched the requested topic.")
                        check(index.snapshot(documentId, source) == snapshot) { "The search index changed. Try again." }
                        selected.joinToString("\n\n") { passageEvidence(it) }
                    } finally { index.close() }
                }
            }
            checkCurrent()
            check(PersistentStudyNotes.sourceHash(app.filesDir, documentId) == sourceHash) {
                "The extracted source changed during presentation preparation."
            }
            val plan = AuPresentationPlanner.plan(evidence, request.visual, sourceComplete = request.wholeDocument || indexedScopePassages != null)
            // The document title and scope are application-owned, not produced by the model.
            val title = documentName.take(160).ifBlank { "Document presentation" }
            var completed = AuPresentationCheckpoint.load(app.filesDir, identity, plan)
            onSnapshot(Snapshot(owner, title, scope, plan, completed, indexedScopePassages))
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
                    onSnapshot(Snapshot(owner, title, scope, plan, completed, indexedScopePassages))
                },
                onProgress = { done, total -> onStage("Saved $done of $total presentation sections") })
        }
    }

    private fun passageEvidence(passage: IndexedPassage): String {
        val reference = passage.page?.let { "Page $it" } ?: "Passage ${passage.ordinal + 1}"
        return "$reference\n${passage.text}"
    }

    /** Stream the complete matched indexed range to a temporary private input
     * for the existing resumable digest. This is derived index evidence (with
     * overlaps and heading recognition limits), not a claim of original chapter
     * extraction completeness. The staged input is deleted on exit; its SHA
     * and the account-scoped digest checkpoint allow exact resume. */
    private suspend fun scopedDigest(
        app: Context, documentId: String, source: File, sourceHash: String,
        identity: AuPresentationCheckpoint.Identity, heading: AuPresentationScope.Heading,
        checkCurrent: suspend () -> Unit, onStage: suspend (String) -> Unit
    ): Pair<String, Int> = withContext(Dispatchers.IO) {
        onStage("Reading the requested indexed heading")
        val root = AuPresentationCheckpoint.scopedDigestRoot(app.filesDir, identity)
        check(root.isDirectory || root.mkdirs()) { "Presentation storage is unavailable." }
        // Fixed staging name under this request's exclusive document lock:
        // a process-death remnant is replaced, not read as committed input.
        val staged = File(root, "source.txt")
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            val index = LocalPassageIndex(app)
            val count = try {
                val snapshot = index.snapshot(documentId, source)
                if (snapshot == null || snapshot.sourceHash != sourceHash)
                    throw Unavailable("The document search index is not ready. Finish document preparation first.")
                var totalBytes = 0L
                val matched = DigestOutputStream(staged.outputStream().buffered(), hash).use { output ->
                    try {
                        AuPresentationScope.visit(heading, snapshot.count, { after ->
                            checkCurrent()
                            index.batchAfter(documentId, after)
                        }) { passage ->
                            val bytes = (passageEvidence(passage) + "\n\n").toByteArray(Charsets.UTF_8)
                            totalBytes += bytes.size
                            if (totalBytes > 128L * 1024 * 1024)
                                throw Unavailable("The indexed heading exceeds the local presentation preparation limit.")
                            output.write(bytes)
                        }
                    } catch (failure: AuPresentationScope.Unavailable) { throw Unavailable(failure.message.orEmpty()) }
                }
                check(index.snapshot(documentId, source) == snapshot) { "The search index changed. Try again." }
                matched
            } finally { index.close() }
            checkCurrent()
            check(PersistentStudyNotes.sourceHash(app.filesDir, documentId) == sourceHash) {
                "The extracted document changed during heading preparation."
            }
            val digestHash = hash.digest().joinToString("") { "%02x".format(it) }
            onStage("Preparing digest from $count matched indexed passages")
            val result = SequentialDocumentDigest.build(app, identity.key, staged, digestHash,
                interactive = true, checkpointRoot = root, expectedModelId = identity.modelId,
                checkExternal = checkCurrent, onStage = onStage,
                onProgress = { onStage("Saved $it heading digest batches") })
            checkCurrent()
            result.text to count
        } finally {
            staged.delete()
        }
    }
}
