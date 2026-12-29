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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
        au.datacube.app.monetization.rememberRewardDelivery(au.datacube.app.monetization.RewardFeature.PODCAST)
    }
    fun generate() {
        transcript = false
        if (session.generating || session.listening || !modelReady || textPreview.isNullOrBlank()) return
        podcastAccess { refund ->
            session.generate(context, documentName, textPreview, refund)
        }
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
        Text(session.stage.ifBlank { "Writing your episode…" })
        TextButton(onClick=session::stopWriting) { Text("Stop writing") }
    }
    if (session.canContinue) {
        Text("${turns.size} of ${session.totalChapters} chapters saved")
        Button(enabled = !listening && modelReady && !textPreview.isNullOrBlank(),
            onClick = { session.continueLesson(context, documentName, textPreview.orEmpty()) }) {
            Text("Finish lesson for free")
        }
    }
    if (turns.isEmpty() || session.replacing) {
        if (!session.generating) {
            LessonDepth(session)
            Text("Hear the key idea, a worked example and a takeaway. Replay anytime for free.")
            Button(onClick=::generate, enabled=modelReady && !textPreview.isNullOrBlank(),
                modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)) { Text("Create podcast") }
            if(!modelReady) Text("Choose an installed chat model in Models to create a podcast.")
        }
    } else {
        val waiting = session.resumeTurn !in turns.indices
        val playing = listening && !session.paused
        val finished = !listening && session.playbackStage == "Completed"
        StudyPanel(accent=true) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Surface(shape=RoundedCornerShape(16.dp),color=StudyBlue,contentColor=Color.White) {
                    Box(Modifier.size(54.dp),contentAlignment=Alignment.Center) {
                        Icon(Icons.Outlined.GraphicEq,null,Modifier.size(30.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(documentName.substringBeforeLast('.').ifBlank { documentName },
                        style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold,
                        maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(when {
                        waiting -> if (session.generating) "Preparing the next chapter" else "End of saved chapters"
                        finished -> "Completed"
                        session.paused -> "Paused"
                        playing && session.activeSpeakerIndex < 0 -> "Preparing audio…"
                        playing -> "Playing"
                        session.resumeTurn > 0 -> "Ready to resume"
                        else -> if (chapters.size == 1) "Ready to play" else "${chapters.size} chapters"
                    },style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                }
                IconToggleButton(checked=session.bookmarkedTurn==chapter,
                    onCheckedChange={ session.bookmarkedTurn=if(it) chapter else null }) {
                    Icon(if(session.bookmarkedTurn==chapter) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                        if(session.bookmarkedTurn==chapter) "Remove chapter bookmark" else "Bookmark chapter")
                }
            }
            if (session.totalChapters > 0 && !waiting && !finished) {
                Text("Chapter ${chapter + 1} of ${session.totalChapters}", style = MaterialTheme.typography.labelMedium)
            }
            if (!waiting) EpisodeTimeline(session)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,
                verticalAlignment=Alignment.CenterVertically) {
                IconButton(enabled=listening && session.durationMs>0,onClick={ session.seek(session.positionMs-15000) }) {
                    SkipFifteen(false)
                }
                FilledIconButton(modifier=Modifier.size(68.dp), enabled = !waiting, onClick={
                    when {
                        !listening -> session.play(context, mobile, rate)
                        session.paused && rate != session.playbackRate -> session.playFrom(context, active, mobile, rate)
                        else -> session.togglePlaybackPause()
                    }
                }, colors=IconButtonDefaults.filledIconButtonColors(containerColor=StudyBlue,contentColor=Color.White)) {
                    Icon(when { playing -> Icons.Outlined.Pause; finished -> Icons.Outlined.Replay; else -> Icons.Outlined.PlayArrow },
                        if(playing) "Pause podcast" else if(finished) "Replay podcast" else "Play podcast", Modifier.size(38.dp))
                }
                IconButton(enabled=listening && session.durationMs>0,onClick={ session.seek(session.positionMs+15000) }) {
                    SkipFifteen(true)
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick={
                    val next = listOf(.75f,1f,1.15f,1.25f,1.4f).firstOrNull { it > rate+.01f } ?: .75f
                    rate=next
                    if (playing) session.playFrom(context, active, mobile, next)
                }) { Text(rate.toString().removeSuffix(".0")+"× speed",fontWeight=FontWeight.Bold) }
                if (listening) TextButton(onClick=session::stopPlayback) { Text("Stop") }
                else if (session.resumeTurn>0) TextButton(onClick=session::restartPlayback) { Text("Start over") }
            }
        }
        session.voiceNotice?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
        StudySwitcher(listOf("Chapters","Transcript"), if(transcript) 1 else 0) { transcript=it==1 }
        val rows = if(transcript) turns.indices.toList() else chapters
        StudyPanel {
            rows.forEachIndexed { number,index ->
                val selected = (if(transcript) active else chapter)==index && (listening || session.resumeTurn>0)
                val time = session.chapterTimes[index]
                if (number>0) HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.5f))
                if (session.totalChapters > PodcastLessonPlan.PER_EPISODE && index % PodcastLessonPlan.PER_EPISODE == 0) {
                    Text("Episode ${index / PodcastLessonPlan.PER_EPISODE + 1}",
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                }
                Row(Modifier.fillMaxWidth().background(
                    if(selected) MaterialTheme.colorScheme.primary.copy(alpha=.13f) else Color.Transparent,
                    RoundedCornerShape(12.dp)).clickable { goTo(index) }.padding(6.dp,10.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    if (!transcript) {
                        Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.primaryContainer) {
                            Box(Modifier.size(36.dp),contentAlignment=Alignment.Center) {
                                if (selected) Icon(Icons.Outlined.GraphicEq,"Current chapter")
                                else Text("%02d".format(number+1),style=MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        if (transcript) Text("Part ${number + 1}",
                            color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelMedium)
                        Text(if (transcript) turns[index].text else turns[index].text.substringBefore(". ").take(96),style=if(transcript) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleSmall,
                            maxLines=if(transcript) Int.MAX_VALUE else 3, overflow=TextOverflow.Ellipsis)
                        if (session.totalChapters == 0 && time!=null) Text(clock(time),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if(session.bookmarkedTurn==index) Icon(Icons.Outlined.Bookmark,"Saved chapter",tint=MaterialTheme.colorScheme.primary)
                    else if(!transcript) Icon(Icons.Outlined.PlayArrow,"Play chapter",tint=MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (!listening && !session.generating) {
            LessonDepth(session)
            OutlinedButton(onClick=::generate,enabled=modelReady && !textPreview.isNullOrBlank()) {
                Icon(Icons.Outlined.Refresh,null)
                Text("Regenerate")
            }
        }
    }
    session.error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
    session.playbackError?.let { Text(it,color=MaterialTheme.colorScheme.error) }
}

@Composable
private fun LessonDepth(session: PodcastOverviewSession) {
    var expanded by remember(session) { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text(session.depth.label)
            Icon(Icons.Outlined.ArrowDropDown, "Choose lesson depth")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            PodcastDepth.entries.forEach { depth ->
                DropdownMenuItem(text = { Text(depth.label) }, onClick = {
                    session.depth = depth
                    expanded = false
                })
            }
        }
    }
    Text(when (session.depth) {
        PodcastDepth.AUTO -> "Length adapts to the material."
        PodcastDepth.QUICK -> "Key ideas in one or two chapters."
        PodcastDepth.STANDARD -> "A guided overview with examples."
        PodcastDepth.DEEP -> "More detail across the document, in up to 36 chapters."
    }, style = MaterialTheme.typography.bodySmall)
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

@Composable
private fun EpisodeTimeline(session: PodcastOverviewSession) {
    val duration = session.durationMs.coerceAtLeast(0L)
    var drag by remember(session,session.listening,session.playbackRate,session.resumeTurn) { mutableStateOf<Float?>(null) }
    val shown = (drag?.toLong() ?: session.positionMs).coerceIn(0L,duration)
    val ratio = shown.toFloat()/duration.coerceAtLeast(1L)
    val samples = session.waveform
    val tint = MaterialTheme.colorScheme.primary
    val canSeek = session.listening && duration>0
    Column {
        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
            Canvas(Modifier.fillMaxWidth().height(54.dp).padding(horizontal=10.dp)) {
                if (samples.isEmpty()) {
                    val start = Offset(0f, center.y)
                    drawLine(tint.copy(alpha=.2f),start,Offset(size.width,center.y),4.dp.toPx(),StrokeCap.Round)
                    if (ratio>0f) drawLine(tint,start,Offset(ratio*size.width,center.y),4.dp.toPx(),StrokeCap.Round)
                    if (canSeek) drawCircle(tint,6.dp.toPx(),Offset(ratio*size.width,center.y))
                    return@Canvas
                }
                val count=(size.width/5.dp.toPx()).toInt().coerceIn(1,120)
                val step=size.width/count
                for (i in 0 until count) {
                    val level=samples[i*samples.size/count].coerceIn(0f,1f)
                    val h=2.dp.toPx()+level*size.height*.37f
                    val x=(i+.5f)*step
                    drawLine(tint.copy(alpha=if(x<=ratio*size.width) 1f else .28f),
                        Offset(x,center.y-h),Offset(x,center.y+h),step*.58f,StrokeCap.Round)
                }
                if (canSeek) drawCircle(tint,5.dp.toPx(),Offset(ratio*size.width,center.y))
            }
            Slider(value=shown.toFloat(),onValueChange={ drag=it },
                modifier=Modifier.fillMaxWidth().semantics { contentDescription="Seek podcast" },
                enabled=canSeek,valueRange=0f..duration.coerceAtLeast(1L).toFloat(),
                colors=SliderDefaults.colors(thumbColor=Color.Transparent,activeTrackColor=Color.Transparent,
                    inactiveTrackColor=Color.Transparent,disabledThumbColor=Color.Transparent,
                    disabledActiveTrackColor=Color.Transparent,disabledInactiveTrackColor=Color.Transparent),
                onValueChangeFinished={ drag?.let { session.seek(it.toLong()) }; drag=null })
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Text(clock(shown),style=MaterialTheme.typography.labelMedium,color=tint)
            if (canSeek) Text("−" + clock(duration-shown), style=MaterialTheme.typography.labelMedium,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if(duration>0) clock(duration) else "—:—",style=MaterialTheme.typography.labelMedium)
        }
    }
}
