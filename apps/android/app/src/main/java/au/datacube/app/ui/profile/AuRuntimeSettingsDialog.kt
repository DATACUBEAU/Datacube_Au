package au.datacube.app.ui.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import au.datacube.app.data.rag.AuRetrievalMode
import au.datacube.app.data.rag.AuRuntimePreferences
import au.datacube.app.ui.common.DataCubeDialog
import kotlin.math.roundToInt

@Composable
internal fun AuRuntimeSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { AuRuntimePreferences(context) }
    val recommended = remember { prefs.recommended() }
    val autoDefault = remember { prefs.initialEffort() }
    var settings by remember { mutableStateOf(prefs.read()) }
    val manual = !settings.automatic
    val aboveRecommended = manual && (settings.chunks > recommended.sourceLimit ||
        settings.outputCap > recommended.outputTokens)
    DataCubeDialog(onDismissRequest = onDismiss, title = { Text("AI performance") }, text = {
        Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Automatic device tuning")
                    Text("Automatic starts at ${autoDefault.label}; device ceiling: ${recommended.label}", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = settings.automatic, onCheckedChange = { settings = settings.copy(automatic = it) })
            }
            HorizontalDivider()
            Text("Document retrieval")
            Text("Hybrid combines keyword and semantic matches. Keyword mode is useful for exact terms.",
                style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AuRetrievalMode.entries.forEach { mode ->
                    FilterChip(selected = (if (manual) settings.retrieval else AuRetrievalMode.HYBRID) == mode,
                        onClick = { settings = settings.copy(retrieval = mode) }, enabled = manual,
                        label = { Text(when (mode) { AuRetrievalMode.HYBRID -> "Hybrid"; AuRetrievalMode.KEYWORD -> "BM25"; AuRetrievalMode.VECTOR -> "Vector" }) })
                }
            }
            Text("Maximum passages: ${if (manual) settings.chunks else autoDefault.sourceLimit}")
            Slider(value = (if (manual) settings.chunks else autoDefault.sourceLimit).toFloat(),
                onValueChange = { settings = settings.copy(chunks = it.roundToInt()) },
                valueRange = 1f..8f, steps = 6, enabled = manual)
            HorizontalDivider()
            Text("Generation parameters")
            Text("Accelerator: CPU (stable)")
            Text("Text context window (experimental)")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 4096, 8192).forEach { window ->
                    FilterChip(selected = (if (manual) settings.contextWindow else 0) == window,
                        enabled = manual, onClick = { settings = settings.copy(contextWindow = window) },
                        label = { Text(if (window == 0) "Model default" else "${window / 1024}K") })
                }
            }
            Text("A smaller context may reduce memory use. Large requests, visual attachments and study tasks retain the model default. Physical-device compatibility is not guaranteed.", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Conditional answer review")
                    Text("Check suspicious citations for complex Deep/Maximum requests.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = settings.reviewAnswers, onCheckedChange = { settings = settings.copy(reviewAnswers = it) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Native evidence tools (experimental)")
                    Text("Gemma 4 · Deep/Maximum only. May increase latency.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = settings.nativeTools, onCheckedChange = { settings = settings.copy(nativeTools = it) })
            }
            Text("Temperature: " + String.format(java.util.Locale.ROOT, "%.2f", if (manual) settings.temperature else .35f))
            Slider(value = if (manual) settings.temperature else .35f, onValueChange = { settings = settings.copy(temperature = it) },
                valueRange = .05f..1.2f, enabled = manual)
            Text("Top-K: ${if (manual) settings.topK else 20}")
            Slider(value = (if (manual) settings.topK else 20).toFloat(), onValueChange = { settings = settings.copy(topK = it.roundToInt()) },
                valueRange = 1f..64f, enabled = manual)
            Text("Chat output ceiling: ${if (manual) settings.outputCap else autoDefault.outputTokens} tokens")
            Slider(value = (if (manual) settings.outputCap else autoDefault.outputTokens).toFloat(),
                onValueChange = { settings = settings.copy(outputCap = (it / 128).roundToInt() * 128) },
                valueRange = 256f..3072f, steps = 21, enabled = manual)
            Text("The current question and chat effort may use less than this ceiling. Study generation retains its own limits.",
                style = MaterialTheme.typography.bodySmall)
            if (aboveRecommended) Text("These settings exceed the recommended device workload. Expect slower responses or higher memory use. AU still protects against critical memory pressure.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { settings = au.datacube.app.data.rag.AuRuntimeSettings() }) { Text("Reset to defaults") }
        }
    }, confirmButton = { Button(onClick = { prefs.save(settings); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
