package au.datacube.app.ui.documents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import au.datacube.app.ui.common.AuRichResponse

/** Uses the chat's existing vertical scroll and native visual renderer. */
@Composable
internal fun AuPresentationCard(snapshot: AuPresentationSession.Snapshot) {
    var sectionIndex by rememberSaveable(snapshot.title, snapshot.scope) { mutableIntStateOf(0) }
    val count = snapshot.completed.size
    Column(Modifier.fillMaxWidth().testTag("au-presentation-card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(snapshot.title, style = MaterialTheme.typography.titleLarge)
        Text(snapshot.scope, style = MaterialTheme.typography.titleSmall)
        Text("Saved $count of ${snapshot.plan.sections.size} planned sections",
            style = MaterialTheme.typography.labelMedium)
        Text(when {
            snapshot.indexedScopePassages != null ->
                "Digest of ${snapshot.indexedScopePassages} matched indexed passages; heading recognition and condensation may omit original details."
            snapshot.plan.digestProcessingComplete ->
                "Based on a condensed document digest; not every original detail is included."
            else -> "Based on selected indexed topic passages, not complete chapter coverage."
        },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!snapshot.plan.digestEvidenceComplete) Text(
            "Retained ${snapshot.plan.retainedEvidenceChunks} of ${snapshot.plan.totalEvidenceChunks} bounded digest groups.",
            style = MaterialTheme.typography.bodySmall)
        if (count == 0) {
            Text("The first section has not been saved yet.")
        } else {
            val index = sectionIndex.coerceIn(0, count - 1)
            val result = snapshot.completed[index]
            var evidenceVisible by remember(result.section.index) { mutableStateOf(false) }
            Text("Section ${result.section.index} · ${result.section.title}", style = MaterialTheme.typography.titleMedium)
            Text(result.section.objective, style = MaterialTheme.typography.bodyMedium)
            SelectionContainer { Text(result.explanation) }
            result.visualPayload?.let { AuRichResponse(it) }
            result.visualNote?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { evidenceVisible = !evidenceVisible }) {
                Text(if (evidenceVisible) "Hide section evidence" else "Show section evidence")
            }
            if (evidenceVisible) SelectionContainer { Text(result.section.sourceEvidence) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { sectionIndex = index - 1 }, enabled = index > 0,
                    modifier = Modifier.weight(1f).testTag("au-presentation-previous")) { Text("Previous") }
                OutlinedButton(onClick = { sectionIndex = index + 1 }, enabled = index + 1 < count,
                    modifier = Modifier.weight(1f).testTag("au-presentation-next")) { Text("Next") }
            }
        }
    }
}
