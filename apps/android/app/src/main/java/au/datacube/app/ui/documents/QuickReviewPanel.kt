package au.datacube.app.ui.documents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import au.datacube.app.data.LocalDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal const val QUICK_REVIEW_TAB = 5

@Composable
internal fun QuickReviewWorkspace(document: LocalDocument, accountId: String?, text: String?,
    loading: Boolean, onOpenModels: () -> Unit, extractionError: String? = null) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        QuickReviewPanel(document, accountId, text, loading, onOpenModels, extractionError)
    }
}

/** Quick recall is independent of model installation, generation and indexing. */
@Composable
internal fun QuickReviewPanel(document: LocalDocument, accountId: String?, text: String?,
    loading: Boolean, onOpenModels: () -> Unit, extractionError: String? = null) {
    val root = LocalContext.current.applicationContext.filesDir
    val scope = rememberCoroutineScope()
    var session by remember(document.id, accountId) { mutableStateOf<QuickReviewSession?>(null) }
    var opening by remember(document.id, accountId) { mutableStateOf(true) }
    var saving by remember(document.id, accountId) { mutableStateOf(false) }
    var message by remember(document.id, accountId) { mutableStateOf<String?>(null) }
    var revealed by remember(document.id, accountId, session?.index) { mutableStateOf(false) }
    var searching by remember(document.id, accountId) { mutableStateOf(false) }

    LaunchedEffect(document.id, accountId, text, saving) {
        if (saving || session?.cards?.size == 5) return@LaunchedEffect
        opening = true
        try {
            if (accountId != null) {
                session = QuickReviewStore.open(root, accountId, document, text)
            } else {
                val cards = QuickReviewBuilder.build(text)
                if (cards.isNotEmpty()) session = QuickReviewSession("", cards)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            message = "Could not open saved review. You can still read your extracted text."
        } finally {
            opening = false
        }
    }

    fun advance(next: QuickReviewSession) {
        if (saving || opening) return
        saving = true
        message = null
        scope.launch {
            try {
                session = if (accountId != null) QuickReviewStore.save(root, accountId, document, next) else next
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = "Progress could not be saved. Please try again."
            } finally {
                saving = false
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("5-minute review", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Selected passages, not whole-document coverage. No AI model required.",
            style = MaterialTheme.typography.bodySmall)
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val current = session
        if (current == null) {
            if (opening || loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Waiting for readable study text…")
            } else {
                Text(extractionError?.takeIf { it.isNotBlank() }
                    ?: if (text.isNullOrBlank()) "No readable text is available. Image-only scans may need OCR before review."
                    else "No complete recall question found yet. Read or search the available excerpts instead.")
                OutlinedButton(onClick = onOpenModels) { Text("Set up a model for AI practice") }
            }
        } else {
            Text("${current.reviewed} of ${current.cards.size} reviewed", style = MaterialTheme.typography.labelLarge)
            LinearProgressIndicator(progress = { current.reviewed.toFloat() / current.cards.size },
                modifier = Modifier.fillMaxWidth())
            if (loading && current.cards.size < 5) {
                Text("More pages are processing. New cards can appear as text becomes available.",
                    style = MaterialTheme.typography.bodySmall)
            }
            val card = current.cards.getOrNull(current.index)
            if (card == null) {
                Text("Quick sample reviewed", style = MaterialTheme.typography.titleMedium)
                Text("This is not a full-document assessment.")
                Button(onClick = { advance(current.copy(index = 0, reviewed = 0)) },
                    enabled = !saving && !opening) { Text("Review again") }
            } else {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Question ${current.index + 1}", style = MaterialTheme.typography.labelLarge)
                        Text(card.prompt, style = MaterialTheme.typography.titleMedium)
                        Text(card.page?.let { "Page $it" } ?: "Extracted document text",
                            style = MaterialTheme.typography.labelMedium)
                        if (card.originalQuestion) {
                            Text("Original question from your document. An answer has not been generated.",
                                style = MaterialTheme.typography.bodySmall)
                        } else {
                            OutlinedButton(onClick = { revealed = !revealed }) {
                                Text(if (revealed) "Hide source" else "Reveal source")
                            }
                            if (revealed) Text(card.source)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { advance(current.copy(index = current.index - 1)) },
                                enabled = current.index > 0 && !saving && !opening) { Text("Previous") }
                            Button(onClick = {
                                val nextIndex = current.index + 1
                                advance(current.copy(index = nextIndex, reviewed = maxOf(current.reviewed, nextIndex)))
                            }, enabled = !saving && !opening) { Text("Mark reviewed") }
                        }
                    }
                }
            }
            Text("For AI explanations or generated answers, open the document chat or set up a model.",
                style = MaterialTheme.typography.bodySmall)
        }
        if (!text.isNullOrBlank()) {
            TextButton(onClick = { searching = !searching }) {
                Text(if (searching) "Hide searchable excerpts" else "Search document excerpts")
            }
            if (searching || (current == null && !opening)) {
                EarlyDocumentExcerpts(text, partial = loading)
            }
        }
    }
}
