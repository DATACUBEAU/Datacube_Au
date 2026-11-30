package au.datacube.app.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Categorizes observed retrieval events, never model-private reasoning.
 * These labels must not be presented as unobserved agent actions.
 */
internal enum class AuActivityKind { SEARCH, EVIDENCE, ANSWER, ERROR, OTHER }

internal fun classifyAuActivity(event: String): AuActivityKind = when {
    listOf("fail", "error", "could not", "interrupted")
        .any { event.contains(it, ignoreCase = true) } -> AuActivityKind.ERROR
    listOf("search", "index", "rank", "bm25", "vector", "semantic", "retriev")
        .any { event.contains(it, ignoreCase = true) } -> AuActivityKind.SEARCH
    listOf("source", "passage", "excerpt", "evidence", "filter", "ground")
        .any { event.contains(it, ignoreCase = true) } -> AuActivityKind.EVIDENCE
    listOf("generat", "answer", "respond")
        .any { event.contains(it, ignoreCase = true) } -> AuActivityKind.ANSWER
    else -> AuActivityKind.OTHER
}

@Composable
fun AuActivityTimeline(
    steps: List<String>,
    modifier: Modifier = Modifier
) {
    if (steps.isEmpty()) return
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        steps.take(16).forEach { step ->
            val failed = classifyAuActivity(step) == AuActivityKind.ERROR
            val tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (failed) Icons.Outlined.ErrorOutline else Icons.Outlined.Circle,
                    contentDescription = if (failed) "Attention" else null,
                    tint = tint, modifier = Modifier.padding(top = 2.dp).size(14.dp))
                Text(step, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = tint)
            }
        }
    }
}

/** Chat status uses a compact text label. Detailed activity is opt-in. */
@Composable
fun AuWorkingStatus(
    stage: String,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    steps: List<String> = emptyList(),
    startedAt: Long = 0L,
    firstVisibleMs: Long? = null,
    hasAnswer: Boolean = false
) {
    var expanded by remember(startedAt) { androidx.compose.runtime.mutableStateOf(false) }
    var pulse by remember(startedAt) { mutableIntStateOf(0) }
    LaunchedEffect(startedAt, hasAnswer) {
        if (!hasAnswer) while (true) { delay(450); pulse = (pulse + 1) % 3 }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { expanded = !expanded }, enabled = steps.isNotEmpty() || stage.isNotBlank(),
                contentPadding = PaddingValues(0.dp)) {
                Text(if (hasAnswer && firstVisibleMs != null) thoughtLabel(firstVisibleMs)
                    else if (hasAnswer) "Responding" else stage.ifBlank { "Thinking" } + ".".repeat(pulse + 1),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (steps.isNotEmpty() || stage.isNotBlank()) Icon(
                    if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                    contentDescription = if (expanded) "Hide AU activity" else "Show AU activity",
                    modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onStop) { Text("Stop", style = MaterialTheme.typography.labelMedium) }
        }
        androidx.compose.animation.AnimatedVisibility(expanded) {
            Column {
                if (stage.isNotBlank()) Text(stage, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                AuActivityTimeline(steps)
            }
        }
    }
}

internal fun thoughtLabel(ms: Long): String = when {
    ms < 1000 -> "AU thought for <1s"
    ms < 60_000 -> "AU thought for " + (ms / 1000) + "s"
    else -> "AU thought for " + (ms / 60_000) + "m " + ((ms / 1000) % 60) + "s"
}

/** Elapsed time is a liveness indicator, not a fabricated completion percentage. */
@Composable
fun AuElapsedFeedback(@Suppress("UNUSED_PARAMETER") stage: String) {
    var elapsed by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        val started = android.os.SystemClock.elapsedRealtime()
        while (true) {
            delay(1000)
            elapsed = ((android.os.SystemClock.elapsedRealtime() - started) / 1000).toInt()
        }
    }
    Text("${elapsed}s", style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun AuCompletedActivity(steps: List<String>, durationMs: Long?, firstVisibleMs: Long? = null, interrupted: Boolean = false) {
    if (steps.isEmpty() && durationMs == null) return
    var expanded by remember { androidx.compose.runtime.mutableStateOf(false) }
    val seconds = durationMs?.div(1000)
    val duration = when {
        interrupted -> "Response interrupted"
        firstVisibleMs != null -> thoughtLabel(firstVisibleMs)
        "Answered a simple greeting locally" in steps -> "Quick reply"
        seconds == null -> "AU activity"
        seconds < 1 -> "AU worked for <1s"
        seconds < 60 -> "AU worked for ${seconds}s"
        else -> "AU worked for ${seconds / 60}m ${seconds % 60}s"
    }
    Column {
        TextButton(onClick = { expanded = !expanded }, enabled = steps.isNotEmpty(),
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
            Text(duration, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (steps.isNotEmpty()) Icon(if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                contentDescription = if (expanded) "Hide AU activity" else "Show AU activity", modifier = Modifier.size(16.dp))
        }
        androidx.compose.animation.AnimatedVisibility(expanded) { AuActivityTimeline(steps) }
    }
}
