package au.datacube.app.ui.documents

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import au.datacube.app.audio.NeuralNarration
import au.datacube.app.audio.SmoothOfflineNarration
import au.datacube.app.audio.PodcastOverviewSession
import au.datacube.app.audio.PodcastSpeaker
import au.datacube.app.ui.common.AuSpeechWaveform
import au.datacube.app.data.rag.LocalGenerativeEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Two-speaker Audio Overview. Script generation belongs to the document,
 * not the composable screen; it can complete after navigating away.
 */
@Composable
fun PodcastConversationPanel(
    documentId: String,
    documentName: String,
    textPreview: String?,
    playbackSpeed: Float
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember(documentId) { PodcastOverviewSession.get(documentId, context) }
    val turns = session.turns
    val modelReady = LocalGenerativeEngine.installed(context)
    val neuralReady = NeuralNarration.installed(context)
    val listening = session.listening
    val activeSpeakerIndex = session.activeSpeakerIndex
    val playbackStage = session.playbackStage
    val playbackError = session.playbackError
    var showTranscript by remember(documentId) { mutableStateOf(false) }
    var smoothVoice by remember(documentId) { mutableStateOf(true) }

    fun startPlayback() {
        if (!smoothVoice && !neuralReady) return
        session.play(context, smoothVoice, playbackSpeed)
    }

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 3.dp
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Podcasts, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("AU Podcast",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleLarge)
                    Text("Listen and learn offline",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(documentName, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            Row(
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = smoothVoice,
                    enabled = !listening,
                    onClick = {
                        if (!listening) smoothVoice = true
                    },
                    label = { Text("Android · fast") }
                )
                FilterChip(
                    selected = !smoothVoice,
                    enabled = neuralReady && !listening,
                    onClick = { smoothVoice = false },
                    label = { Text("Kokoro · neural") }
                )
            }
            if (turns.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(50.dp)) {
                        Text("HOST", modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    Text("asks and explores", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(50.dp)) {
                        Text("GUIDE", modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Headphones, null, tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Audio overview", style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold)
                                Text(if (session.paused) "Paused" else if (listening) playbackStage
                                    else if (session.positionMs > 0L && session.positionMs >= session.durationMs) "Completed"
                                    else "Ready to listen", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        AuSpeechWaveform(session.waveform, session.positionMs, session.durationMs,
                            enabled = listening && session.durationMs > 0L, onSeek = session::seek)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(formatPodcastTime(session.positionMs), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(formatPodcastTime(session.durationMs), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        LinearProgressIndicator(
                            progress = { if (session.durationMs <= 0L) 0f else
                                (session.positionMs.toFloat() / session.durationMs.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically) {
                            IconButton(enabled = listening && session.durationMs > 0,
                                onClick = { session.seek(session.positionMs - 15_000L) }) {
                                Icon(Icons.Outlined.Replay, "Back 15 seconds")
                            }
                            FilledIconButton(
                                modifier = Modifier.size(60.dp),
                                enabled = (smoothVoice || neuralReady) && !session.generating,
                                onClick = { if (listening) session.togglePlaybackPause() else startPlayback() }
                            ) {
                                Icon(if (listening && !session.paused) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                    if (listening && !session.paused) "Pause podcast" else "Play podcast",
                                    modifier = Modifier.size(32.dp))
                            }
                            IconButton(
                                enabled = turns.isNotEmpty() && (listening || session.paused || session.resumeTurn > 0),
                                onClick = session::stopPlayback
                            ) {
                                Icon(Icons.Outlined.Stop, "Stop podcast")
                            }
                            IconButton(enabled = listening && session.durationMs > 0,
                                onClick = { session.seek(session.positionMs + 15_000L) }) {
                                Icon(Icons.Outlined.Forward, "Forward 15 seconds")
                            }
                        }
                        if (listening && activeSpeakerIndex >= 0) {
                            Text(if (turns.getOrNull(activeSpeakerIndex)?.speaker == PodcastSpeaker.HOST) "Host speaking" else "Guide speaking",
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        }
                        session.voiceNotice?.let {
                            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                        if (!smoothVoice && !listening)
                            Text("Neural voice can be slower on some phones. AU falls back to Android if audio stalls.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (listening && activeSpeakerIndex < 0) {
                au.datacube.app.ui.common.AuElapsedFeedback(playbackStage)
            }
            if (session.generating) {
                au.datacube.app.ui.common.AuElapsedFeedback(session.stage)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(session.stage.ifBlank { "AU is preparing your podcast" },
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodyMedium)
                Text("You can leave while AU prepares the podcast.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = session::stop) { Text("Stop") }
            } else if (turns.isEmpty()) {
                Text(
                    "A curious host asks questions about your document, and a guide explains the answers. Choose a voice and listen offline.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(
                    enabled = modelReady && !textPreview.isNullOrBlank(),
                    onClick = {
                        session.generate(
                            context = context,
                            documentName = documentName,
                            extractedText = textPreview.orEmpty()
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Headphones, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Create podcast")
                }
                if (!modelReady) {
                    Text("Choose and install a chat model in Models to write the conversation.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (session.paused) "Paused"
                        else if (listening && activeSpeakerIndex >= 0) "Speaking ${activeSpeakerIndex + 1} of ${turns.size}"
                        else if (listening) playbackStage.ifBlank { "Preparing audio" }
                        else if (session.resumeTurn > 0) "Resume at part ${session.resumeTurn + 1} of ${turns.size}"
                        else "${turns.size} parts ready",
                        modifier = Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (listening && !session.paused && activeSpeakerIndex < 0) CircularProgressIndicator(
                        Modifier.size(18.dp), strokeWidth = 2.dp)
                }
                if (listening) TextButton(onClick = session::stopPlayback) { Text("Stop audio") }
                if (!listening && session.resumeTurn > 0) TextButton(onClick = session::restartPlayback) { Text("Restart") }
                OutlinedButton(
                    onClick = {
                        if (!listening) session.generate(context, documentName, textPreview.orEmpty())
                    },
                    enabled = !listening && modelReady && !textPreview.isNullOrBlank()
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Regenerate")
                }
                if (!smoothVoice && !neuralReady) {
                    Text("Install Kokoro in Models, or choose Mobile voice.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
                TextButton(onClick = { showTranscript = !showTranscript }) {
                    Text(if (showTranscript) "Hide transcript" else "View transcript")
                    Spacer(Modifier.width(6.dp))
                    Icon(if (showTranscript) Icons.Outlined.ExpandLess
                        else Icons.Outlined.ExpandMore, null)
                }
                if (showTranscript) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState())
                            .animateContentSize(),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        turns.forEachIndexed { index, turn ->
                            Surface(
                                color = if (index == activeSpeakerIndex && listening)
                                    MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(13.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(
                                        if (turn.speaker == PodcastSpeaker.HOST) "Host"
                                        else "Guide",
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    Text(turn.text,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
            }
            session.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            playbackError?.let {
                Text(it, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            Text("Prepared from extracted document passages on this device. Review the transcript for accuracy.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall)
        }
    }
}



private fun formatPodcastTime(milliseconds: Long): String {
    val totalSeconds = (milliseconds.coerceAtLeast(0L) / 1000L)
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
