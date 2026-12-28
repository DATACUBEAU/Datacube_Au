package au.datacube.app.ui.documents

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private fun elapsedSeconds(progress: PracticeProgress) =
    ((System.nanoTime() - progress.startedAt) / 1_000_000_000L).coerceAtLeast(0L)

private fun timeLabel(seconds: Long) = "%02d:%02d".format(seconds / 60, seconds % 60)

@Composable
private fun QuizClock(progress: PracticeProgress) {
    var seconds by remember(progress) { mutableStateOf(elapsedSeconds(progress)) }
    LaunchedEffect(progress) {
        while (true) {
            seconds = elapsedSeconds(progress)
            delay(1000)
        }
    }
    Surface(shape=CircleShape, color=MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(horizontal=10.dp, vertical=6.dp),
            verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            Icon(Icons.Outlined.Schedule, "Elapsed time", Modifier.size(16.dp))
            Text(timeLabel(seconds), style=MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun ChoicePracticePanel(session: GeneratedStudySession) {
    val progress = session.practiceProgress
    val questions = session.practiceSet
    var current by progress.currentIndex
    var answers by progress.answers
    var flagged by progress.flagged
    var review by remember(progress) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val question = questions.getOrNull(current) ?: return
    val counts = ChoicePractice.score(questions,answers)
    if (progress.completed.value) {
        StudyProgress(counts.correct, counts.total, "${counts.percent}% correct",
            "${counts.incorrect} incorrect · ${counts.skipped} skipped · ${timeLabel(progress.elapsedAtFinish.value)}")
        if (counts.correct < counts.total) {
            Button(onClick={ session.review(ChoicePractice.retry(questions, answers)) },
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("Retry missed questions") }
        }
        OutlinedButton(onClick={ progress.started.value=false },modifier=Modifier.fillMaxWidth()) { Text("New practice") }
        StudyHeading(Icons.Outlined.MenuBook,"Review answers")
        questions.forEachIndexed { index, q ->
            val response = answers[index]
            val correct = response == q.modelAnswer
            var open by remember(progress,index) { mutableStateOf(false) }
            StudyPanel {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Question ${index+1}",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                    if (index in flagged) Icon(Icons.Outlined.Flag,"Flagged",Modifier.size(18.dp))
                    Text(when { correct -> "Correct"; response==null -> "Skipped"; else -> "Incorrect" },
                        color=if (correct) colors.primary else colors.error,style=MaterialTheme.typography.labelLarge)
                }
                Text(q.prompt,style=MaterialTheme.typography.bodyMedium)
                HorizontalDivider()
                if (!correct && response != null) Text("Your answer · $response",color=colors.error)
                Text("Correct answer · ${q.modelAnswer}",color=colors.primary,fontWeight=FontWeight.SemiBold)
                TextButton(onClick={ open = !open }) {
                    Text(if (open) "Hide passage" else q.page?.let { "View page $it passage" } ?: "View passage")
                }
                if (open) Text(q.reference,style=MaterialTheme.typography.bodyMedium)
            }
        }
        return
    }
    if (review) {
        StudyPanel {
            Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                Text("Review quiz", Modifier.weight(1f), style=MaterialTheme.typography.titleMedium,
                    fontWeight=FontWeight.Bold)
                QuizClock(progress)
            }
            Text("${counts.total-counts.skipped} answered · ${counts.skipped} skipped · ${flagged.size} flagged")
            questions.indices.chunked(4).forEach { group ->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    group.forEach { i ->
                        val marked = i in flagged
                        val answered = i in answers
                        Surface(onClick={ current=i; review=false },modifier=Modifier.weight(1f),
                            color=if(answered) colors.primaryContainer else colors.surface,
                            border=BorderStroke(1.dp,if(marked) colors.primary else colors.outlineVariant),
                            shape=RoundedCornerShape(12.dp)) {
                            Row(Modifier.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.Center) {
                                Text((i+1).toString())
                                if (marked) Icon(Icons.Outlined.Flag,"Flagged",Modifier.size(16.dp))
                                else if(answered) Icon(Icons.Outlined.Check,"Answered",Modifier.size(16.dp))
                            }
                        }
                    }
                    repeat(4-group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Button(onClick={
                progress.elapsedAtFinish.value=elapsedSeconds(progress)
                progress.completed.value=true
            },modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("Submit quiz") }
            TextButton(onClick={ review=false }) { Text("Back to question") }
        }
        return
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Question ${current+1} of ${questions.size}", style=MaterialTheme.typography.titleMedium)
            Text("${counts.total-counts.skipped} answered", style=MaterialTheme.typography.labelMedium,
                color=colors.onSurfaceVariant)
        }
        QuizClock(progress)
        IconButton(onClick={progress.started.value=false}) { Icon(Icons.Outlined.Tune,"Change practice format") }
        IconToggleButton(checked=current in flagged,onCheckedChange={
            flagged=if(it) flagged+current else flagged-current
        }) { Icon(Icons.Outlined.Flag,if(current in flagged) "Remove flag" else "Flag for review",
            tint=if(current in flagged) colors.primary else colors.onSurfaceVariant) }
    }
    LinearProgressIndicator(progress={ (counts.total-counts.skipped).toFloat()/counts.total },
        modifier=Modifier.fillMaxWidth())
    StudyPanel {
        Text(question.topic,style=MaterialTheme.typography.labelLarge,color=colors.primary)
        Text(question.prompt,style=MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            question.options.forEachIndexed { i, option ->
                val chosen = answers[current] == option
                Surface(color=if(chosen) colors.primaryContainer else colors.surface,
                    border=BorderStroke(if(chosen) 2.dp else 1.dp,if(chosen) colors.primary else colors.outlineVariant),
                    shape=RoundedCornerShape(14.dp)) {
                    Row(Modifier.fillMaxWidth().selectable(selected=chosen,role=Role.RadioButton,
                        onClick={ answers=answers+(current to option) }).heightIn(min=52.dp).padding(12.dp),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Surface(shape=CircleShape, color=if(chosen) colors.primary else colors.surfaceContainerHigh,
                            contentColor=if(chosen) colors.onPrimary else colors.onSurfaceVariant) {
                            Box(Modifier.size(32.dp), contentAlignment=Alignment.Center) {
                                Text(('A'+i).toString(),fontWeight=FontWeight.Bold)
                            }
                        }
                        Text(option,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge)
                        if (chosen) Icon(Icons.Outlined.Check,null,Modifier.size(20.dp),tint=colors.primary)
                        else Spacer(Modifier.size(20.dp))
                    }
                }
            }
        }
    }
    val displayed = current
    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick={ current=(displayed-1).coerceAtLeast(0) },enabled=current>0,modifier=Modifier.weight(1f)) { Text("Previous") }
        Button(onClick={ if(displayed==questions.lastIndex) review=true else current=displayed+1 },modifier=Modifier.weight(1f)) {
            Text(if(current==questions.lastIndex) "Review" else if (current in answers) "Next" else "Skip")
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
        TextButton(onClick={review=true}) { Text("All questions") }
        if (current in answers) TextButton(onClick={ answers=answers-current }) { Text("Clear choice") }
    }
}
