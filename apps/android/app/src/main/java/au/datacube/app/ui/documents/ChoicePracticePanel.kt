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

private fun clockSeconds(progress: PracticeProgress) =
    if (progress.durationSeconds > 0) (progress.durationSeconds - progress.elapsed()).coerceAtLeast(0)
    else progress.elapsed()

private fun timeLabel(seconds: Long) = "%02d:%02d".format(seconds / 60, seconds % 60)

@Composable
internal fun QuizClock(progress: PracticeProgress) {
    var seconds by remember(progress) { mutableStateOf(clockSeconds(progress)) }
    LaunchedEffect(progress) {
        while (true) {
            seconds = clockSeconds(progress)
            if (seconds == 0L && progress.durationSeconds > 0) {
                progress.submitIfDue()
                break
            }
            delay(500)
        }
    }
    val urgent = progress.durationSeconds > 0 && seconds <= 60
    Surface(shape=CircleShape,
        color=if (urgent) androidx.compose.ui.graphics.Color(0xFFFFE4C2) else MaterialTheme.colorScheme.primaryContainer,
        contentColor=if (urgent) androidx.compose.ui.graphics.Color(0xFF713800) else MaterialTheme.colorScheme.onPrimaryContainer) {
        Row(Modifier.padding(horizontal=10.dp, vertical=6.dp),
            verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            Icon(Icons.Outlined.Schedule, if (progress.durationSeconds > 0) "Time remaining" else "Elapsed time", Modifier.size(16.dp))
            Text(timeLabel(seconds), style=MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun ChoicePracticePanel(session: GeneratedStudySession) {
    val progress = session.practiceProgress
    val questions = session.practiceSet
    var current by progress.currentIndex
    val answers by progress.answers
    var flagged by progress.flagged
    var review by remember(progress) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val question = questions.getOrNull(current) ?: return
    val counts = remember(questions, answers) { ChoicePractice.score(questions,answers) }
    val answeredCount = answers.values.count { it.isNotBlank() }
    val theoryCount = questions.size - counts.total
    if (progress.completed.value) {
        if (progress.durationSeconds > 0 && progress.elapsedAtFinish.value >= progress.durationSeconds)
            Text("Time up · Submitted automatically", color=colors.primary)
        StudyProgress(counts.correct, counts.total, "OBJ · ${counts.percent}% correct",
            "${counts.incorrect} incorrect · ${counts.skipped} skipped · ${timeLabel(progress.elapsedAtFinish.value)}")
        if (theoryCount > 0) {
            val written = questions.indices.count { questions[it].options.isEmpty() && !answers[it].isNullOrBlank() }
            Text("Theory · $written of $theoryCount answered · Self-review", style = MaterialTheme.typography.titleSmall)
        }
        if (counts.correct < counts.total) {
            val revise = questions.indices.asSequence().filter { index ->
                questions[index].options.isNotEmpty() && answers[index] != questions[index].modelAnswer
            }.map { index ->
                val missed = questions[index]
                val concept = if (missed.topic == "Application")
                    ExamMaterial.equationName(missed.reference) ?: missed.reference.substringBefore(" =").substringBefore(" is ").take(40)
                else missed.modelAnswer
                concept + (missed.page?.let { " (p. $it)" } ?: "")
            }.distinct().take(3).joinToString()
            Text("Review next · $revise", style = MaterialTheme.typography.bodyMedium)
            Button(onClick={ session.review(ChoicePractice.retry(questions, answers), (progress.durationSeconds / 60).toInt()) },
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("Retry missed OBJ") }
        }
        OutlinedButton(onClick={ progress.started.value=false },modifier=Modifier.fillMaxWidth()) { Text("New practice") }
        StudyHeading(Icons.Outlined.MenuBook,"Review answers")
        var page by remember(progress) { mutableIntStateOf(0) }
        PageControls(page, questions.size) { page=it }
        questions.indices.drop(page*12).take(12).forEach { index ->
            val q = questions[index]
            val response = answers[index]
            val theory = q.options.isEmpty()
            val correct = !theory && response == q.modelAnswer
            var open by remember(progress,index) { mutableStateOf(false) }
            StudyPanel {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Question ${index+1}",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                    if (index in flagged) Icon(Icons.Outlined.Flag,"Flagged",Modifier.size(18.dp))
                    Text(when { correct -> "Correct"; response.isNullOrBlank() -> "Skipped"; theory -> "Self-review"; else -> "Incorrect" },
                        color=if (correct || theory) colors.primary else colors.error,style=MaterialTheme.typography.labelLarge)
                }
                Text(q.prompt,style=MaterialTheme.typography.bodyMedium)
                HorizontalDivider()
                if (!correct && response != null) Text("Your answer · $response",color=if (theory) colors.onSurface else colors.error)
                Text((if (theory) "Review guide · " else "Correct answer · ") + q.modelAnswer,color=colors.primary,fontWeight=FontWeight.SemiBold)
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
            Text("$answeredCount answered · ${questions.size-answeredCount} skipped · ${flagged.size} flagged")
            var page by remember { mutableIntStateOf(current / 12) }
            PageControls(page, questions.size) { page=it }
            questions.indices.drop(page*12).take(12).chunked(4).forEach { group ->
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
                progress.finish()
            },modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("Submit quiz") }
            TextButton(onClick={ review=false }) { Text("Back to question") }
        }
        return
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${current+1} / ${questions.size}", style=MaterialTheme.typography.titleMedium)
            Text("$answeredCount answered", style=MaterialTheme.typography.labelMedium,
                color=colors.onSurfaceVariant)
        }
        QuizClock(progress)
        IconButton(onClick={progress.started.value=false}) { Icon(Icons.Outlined.Tune,"Change practice format") }
        IconToggleButton(checked=current in flagged,onCheckedChange={
            flagged=if(it) flagged+current else flagged-current
        }) { Icon(Icons.Outlined.Flag,if(current in flagged) "Remove flag" else "Flag for review",
            tint=if(current in flagged) colors.primary else colors.onSurfaceVariant) }
    }
    LinearProgressIndicator(progress={ answeredCount.toFloat()/questions.size },
        modifier=Modifier.fillMaxWidth())
    StudyPanel {
        Text(if (question.options.isEmpty()) "Theory" else "OBJ · ${question.topic}",style=MaterialTheme.typography.labelLarge,color=colors.primary)
        Text(question.prompt,style=MaterialTheme.typography.titleMedium)
        if (question.options.isEmpty()) {
            OutlinedTextField(value = answers[current].orEmpty(), onValueChange = {
                progress.choose(current, it.take(6000).takeUnless { value -> value.isEmpty() })
            }, label = { Text("Your answer and working") }, minLines = 5,
                modifier = Modifier.fillMaxWidth())
        } else Column(Modifier.selectableGroup(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            question.options.forEachIndexed { i, option ->
                val chosen = answers[current] == option
                Surface(color=if(chosen) colors.primaryContainer else colors.surface,
                    border=BorderStroke(if(chosen) 2.dp else 1.dp,if(chosen) colors.primary else colors.outlineVariant),
                    shape=RoundedCornerShape(14.dp)) {
                    Row(Modifier.fillMaxWidth().selectable(selected=chosen,role=Role.RadioButton,
                        onClick={ progress.choose(current, option) }).heightIn(min=52.dp).padding(12.dp),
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
        if (current in answers) TextButton(onClick={ progress.choose(current, null) }) { Text(if (question.options.isEmpty()) "Clear answer" else "Clear choice") }
    }
}

@Composable
internal fun PageControls(page: Int, size: Int, change: (Int) -> Unit) {
    if (size <= 12) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween,
        verticalAlignment=Alignment.CenterVertically) {
        TextButton(enabled=page>0,onClick={change(page-1)}) { Text("Earlier") }
        Text("${page*12+1}–${minOf(page*12+12,size)} of $size")
        TextButton(enabled=(page+1)*12<size,onClick={change(page+1)}) { Text("Later") }
    }
}
