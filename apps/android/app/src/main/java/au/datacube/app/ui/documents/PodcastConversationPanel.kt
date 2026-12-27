package au.datacube.app.ui.documents

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import au.datacube.app.audio.*
import au.datacube.app.data.rag.LocalGenerativeEngine
import au.datacube.app.ui.common.DataCubeDialog
import kotlinx.coroutines.CancellationException

private fun clock(ms: Long): String = "%02d:%02d".format(ms / 60000, (ms / 1000) % 60)

@Composable
fun PodcastConversationPanel(documentId: String, documentName: String, textPreview: String?, playbackSpeed: Float) {
    val context = LocalContext.current
    val session = remember(documentId) { PodcastOverviewSession.get(documentId, context) }
    val preferences = remember(context) { OfflineNarrationPreferences(context) }
    val turns = session.turns
    val modelReady = LocalGenerativeEngine.installed(context)
    val neuralReady = NeuralNarration.installed(context)
    var voices by remember(documentId) { mutableStateOf(false) }
    var mobile by remember(documentId) { mutableStateOf(session.mobileNarrator != false || !neuralReady) }
    var rate by remember(documentId) { mutableFloatStateOf(session.playbackRate ?: playbackSpeed) }
    var transcript by remember(documentId) { mutableStateOf(false) }
    val listening = session.listening
    val active = session.activeSpeakerIndex.takeIf { it >= 0 } ?: session.resumeTurn
    val chapter = (active downTo 0).firstOrNull { turns.getOrNull(it)?.speaker == PodcastSpeaker.HOST } ?: 0
    val podcastAccess = key(documentId) {
        au.datacube.app.monetization.rememberRewardAction(au.datacube.app.monetization.RewardFeature.PODCAST)
    }
    fun generate() {
        transcript = false
        podcastAccess { session.generate(context, documentName, textPreview.orEmpty()) }
    }
    fun goTo(index: Int) {
        val time = session.chapterTimes[index]
        if (listening && time != null && time < session.durationMs) {
            session.seek(time)
            if(session.paused) session.togglePlaybackPause()
        } else session.playFrom(context, index, mobile, rate)
    }

    if (voices) {
        var installed by remember { mutableStateOf<List<android.speech.tts.Voice>>(emptyList()) }
        var choice by remember { mutableStateOf(preferences.voiceName) }
        var preset by remember { mutableStateOf(preferences.neuralVoice) }
        LaunchedEffect(Unit) {
            installed = try { SmoothOfflineNarration.voiceChoices(context) }
                catch(c: CancellationException) { throw c } catch (_: Exception) { emptyList() }
        }
        DataCubeDialog(onDismissRequest={ voices=false }, title={ Text("Narrator voice") },text={
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(mobile,{ mobile=true },label={ Text("Android") })
                FilterChip(!mobile,{ mobile=false },enabled=neuralReady,label={ Text("Kokoro") })
            }
            if (!neuralReady) Text("Install Kokoro in Models for more voices.",style=MaterialTheme.typography.bodySmall)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val choices = if(mobile) listOf("" to "System default") +
                    installed.map { it.name to (it.locale.displayName + " · " + it.name) }
                    else NeuralNarration.presetVoices.toList()
                choices.forEach { (id,label) ->
                    val selected = if(mobile) choice == id else preset == id
                    Row(Modifier.fillMaxWidth().clickable {
                        if(mobile) { choice=id; preferences.voiceName=id }
                        else { preset=id; preferences.neuralVoice=id }
                    }.padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                        RadioButton(selected,null)
                        Spacer(Modifier.width(10.dp))
                        Text(label,style=MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },confirmButton={ TextButton(onClick={ voices=false }) { Text("Done") } })
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text("Podcast",Modifier.weight(1f),style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
        TextButton(onClick={ voices=true }, enabled=!listening && !session.generating) {
            Text("Voices")
        }
    }
    val chapters = turns.indices.filter { turns[it].speaker == PodcastSpeaker.HOST }
    if (session.generating) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("Writing your episode…")
        TextButton(onClick=session::stop) { Text("Stop") }
    } else if (turns.isEmpty()) {
        Text("Listen to a summary of this document.")
        Button(onClick=::generate, enabled=modelReady && !textPreview.isNullOrBlank(),
            modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)) { Text("Create podcast") }
        if(!modelReady) Text("Choose an installed chat model in Models to create a podcast.")
    } else {
        val total = session.durationMs
        var drag by remember(documentId, listening) { mutableStateOf<Float?>(null) }
        val shown = drag?.toLong() ?: session.positionMs
        Column {
            Slider(value=shown.coerceIn(0L,total).toFloat(), onValueChange={ drag=it },
                valueRange=0f..total.coerceAtLeast(1L).toFloat(),enabled=listening && total>0L,
                onValueChangeFinished={ drag?.let { session.seek(it.toLong()) }; drag=null })
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text(clock(shown))
                Text(if(total>0L) clock(total) else "—:—")
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            TextButton(contentPadding=PaddingValues(3.dp),onClick={
                val next = listOf(.75f,1f,1.15f,1.25f,1.4f).firstOrNull { it > rate+.01f } ?: .75f
                rate=next
                if (listening && !session.paused) session.playFrom(context, active, mobile, next)
            }) { Text(rate.toString().removeSuffix(".0")+"×",fontWeight=FontWeight.Bold) }
            IconButton(enabled=listening && total>0,onClick={ session.seek(session.positionMs-15000) }) {
                SkipFifteen(forward = false)
            }
            FilledIconButton(modifier=Modifier.size(64.dp), onClick={
                when {
                    !listening -> session.play(context, mobile, rate)
                    session.paused && rate != session.playbackRate -> session.playFrom(context, active, mobile, rate)
                    else -> session.togglePlaybackPause()
                }
            }, colors=IconButtonDefaults.filledIconButtonColors(containerColor=StudyBlue,contentColor=Color.White)) {
                Icon(if(listening && !session.paused) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    if(listening && !session.paused) "Pause podcast" else "Play podcast", Modifier.size(36.dp))
            }
            IconButton(enabled=listening && total>0,onClick={ session.seek(session.positionMs+15000) }) {
                SkipFifteen(forward = true)
            }
            IconToggleButton(checked=session.bookmarkedTurn==chapter,
                onCheckedChange={ session.bookmarkedTurn=if(it) chapter else null }) {
                Icon(if(session.bookmarkedTurn==chapter) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                    "Bookmark chapter")
            }
        }
        if (listening) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(when {
                    session.paused -> "Paused"
                    session.activeSpeakerIndex < 0 -> "Preparing audio…"
                    else -> "Playing"
                }, Modifier.weight(1f), style=MaterialTheme.typography.labelMedium)
                TextButton(onClick=session::stopPlayback) { Text("Stop") }
            }
        } else if (session.resumeTurn>0) TextButton(onClick=session::restartPlayback) { Text("Restart from beginning") }
        session.voiceNotice?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
        TabRow(selectedTabIndex=if(transcript) 1 else 0,containerColor=Color.Transparent) {
            listOf("Chapters","Transcript").forEachIndexed { i,label ->
                Tab(selected=transcript==(i==1),onClick={ transcript=i==1 },text={ Text(label) })
            }
        }
        val rows = if(transcript) turns.indices.toList() else chapters
        Column {
            rows.forEach { index ->
                val selected = (if(transcript) active else chapter)==index && (listening || session.resumeTurn>0)
                val time = session.chapterTimes[index]
                Row(Modifier.fillMaxWidth().background(
                    if(selected) MaterialTheme.colorScheme.primary.copy(alpha=.13f) else Color.Transparent,
                    RoundedCornerShape(12.dp)).clickable { goTo(index) }.padding(10.dp,16.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    if (!transcript) {
                        Text(time?.let { clock(it) } ?: "%02d".format(chapters.indexOf(index)+1),
                            style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(14.dp))
                    }
                    Text(turns[index].text,Modifier.weight(1f),color=if(selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                        fontWeight=if(!transcript || turns[index].speaker==PodcastSpeaker.HOST)
                            FontWeight.SemiBold else FontWeight.Normal)
                    if(session.bookmarkedTurn==index) Icon(Icons.Outlined.Bookmark,"Saved chapter",
                        tint=MaterialTheme.colorScheme.primary)
                    else if(selected) Icon(Icons.Outlined.GraphicEq,"Current part",tint=MaterialTheme.colorScheme.primary)
                }
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.5f))
            }
        }
        if(!listening) OutlinedButton(onClick=::generate,enabled=modelReady && !textPreview.isNullOrBlank()) {
            Icon(Icons.Outlined.Refresh,null)
            Text("Regenerate")
        }
    }
    session.error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
    session.playbackError?.let { Text(it,color=MaterialTheme.colorScheme.error) }
}

@Composable
private fun SkipFifteen(forward: Boolean) {
    Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Replay, if (forward) "Forward 15 seconds" else "Back 15 seconds",
            Modifier.fillMaxSize().graphicsLayer { scaleX = if (forward) -1f else 1f })
        Text("15", modifier = Modifier.offset(y = 2.dp), style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold)
    }
}
