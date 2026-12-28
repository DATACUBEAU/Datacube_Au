package au.datacube.app.ui.documents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val priority = Regex("""(?im)^[ \t#*\d.)-]*PRIORITY[ *]*:[ *]*([^\r\n]+)""")

internal fun examQuestions(raw: String, sources: List<SourceSnippet>): List<GeneratedPracticeQuestion> {
    val groups = priority.split(raw)
    val parsed = groups.flatMap { GeneratedPracticeParser.parse(it, sources) }
        .distinctBy { it.prompt.lowercase() }.take(8)
    return parsed.ifEmpty { GeneratedPracticeParser.fromPassages(sources, 5, "All topics", "Recall") }
}

@Composable
internal fun ForecastSheet(documentId: String, raw: String, sources: List<SourceSnippet>,
    canPractice: Boolean, practice: (List<GeneratedPracticeQuestion>) -> Unit) {
    val questions = remember(raw,sources) { examQuestions(raw,sources) }
    val ranked = remember(raw) {
        val labels = priority.findAll(raw).map { StudyFormat.plain(it.groupValues[1]) }.toList()
        val groups = priority.split(raw).drop(1)
        labels.zip(groups).map { (title, details) ->
            title to StudyFormat.clean(StudyFormat.plain(details.lineSequence().takeWhile {
                !it.contains(Regex("""(?i)\b(?:QUESTION|ANSWER|TOPIC|SOURCE)\W*:"""))
            }.joinToString(" ")))
        }.filter { it.first.isNotBlank() }.distinctBy { it.first.lowercase() }.take(8)
            .ifEmpty { GeneratedStudySectionParser.parse(raw).map { it.topic to it.details }
                .filter { it.first.isNotBlank() } }
    }
    val session = remember(documentId) { GeneratedStudySessions.get(documentId, GeneratedStudyMode.REVISION) }
    val reviewed = session.reviewedTopics.filterTo(mutableSetOf()) { it in ranked.indices }
    val saved = session.priorityQuestions
    var detail by remember(documentId,raw) { mutableIntStateOf(-1) }
    var selected by remember(documentId,raw) { mutableIntStateOf(-1) }
    val colors = MaterialTheme.colorScheme
    if (ranked.isNotEmpty()) {
        val next = ranked.indices.firstOrNull { it !in reviewed }
        StudyProgress(reviewed.size, ranked.size, "Topics reviewed",
            if (next == null) "Ready for practice" else "Up next · " + ranked[next].first)
        StudyPanel {
            StudyHeading(Icons.Outlined.Layers, "Key topics")
            ranked.forEachIndexed { index, (title, explanation) ->
                if (index > 0) HorizontalDivider()
                val checked = index in reviewed
                Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(checked, onCheckedChange={
                        session.reviewedTopics = if (it) reviewed + index else reviewed - index
                    },modifier=Modifier.semantics { contentDescription = "Reviewed $title" })
                    Row(Modifier.weight(1f).clickable(enabled=explanation.isNotBlank()) {
                        detail = if (detail == index) -1 else index
                    }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title,style=MaterialTheme.typography.titleSmall)
                            if (index == next) Text("Next to review",style=MaterialTheme.typography.labelSmall,color=colors.primary)
                        }
                        if (explanation.isNotBlank()) Icon(if(detail==index) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            if(detail==index) "Hide tip" else "Review tip",tint=colors.primary)
                    }
                }
                AnimatedVisibility(visible=detail==index) {
                    Text(explanation.removePrefix("Review tip:").trim(),style=MaterialTheme.typography.bodyMedium)
                }
            }
        }
    } else au.datacube.app.ui.common.AuRichResponse(raw)
    if (questions.isEmpty()) return
    val recall = questions.first().topic == "From the text"
    StudyPanel {
        StudyHeading(Icons.Outlined.MenuBook, (if (recall) "Review questions" else "Likely questions") + " (" + questions.size + ")")
        if (recall) Text("Fill in the blanks using your notes.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        questions.forEachIndexed { i, q ->
            if (i > 0) HorizontalDivider()
            val open = selected == i
            val marked = q.prompt in saved
            Row(Modifier.fillMaxWidth().clickable { selected=if(open) -1 else i }.heightIn(min=52.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Surface(shape=CircleShape, color=if(marked) colors.primary else colors.primaryContainer) {
                    Box(Modifier.size(30.dp),contentAlignment=Alignment.Center) {
                        Text((i+1).toString(),style=MaterialTheme.typography.labelLarge)
                    }
                }
                Text(q.prompt.removePrefix("Which word completes this sentence?\n"),Modifier.weight(1f),
                    style=MaterialTheme.typography.bodyMedium,maxLines=if(open) Int.MAX_VALUE else 2,overflow=TextOverflow.Ellipsis)
                Icon(if(open) Icons.Outlined.ExpandLess else Icons.Outlined.ChevronRight,
                    if(open) "Collapse question" else "Show answer",tint=colors.primary)
            }
            AnimatedVisibility(visible=open) {
                Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text("Answer",style=MaterialTheme.typography.labelLarge,color=colors.primary)
                    Text(q.modelAnswer, style=MaterialTheme.typography.bodyMedium, fontWeight=FontWeight.SemiBold)
                    if (q.reference != q.modelAnswer) Text(q.reference,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(q.page?.let { "Page $it" } ?: "Notes", Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                        TextButton(onClick={ session.priorityQuestions=if(marked) saved-q.prompt else saved+q.prompt }) {
                            Text(if(marked) "Remove priority" else "Practice first")
                        }
                    }
                }
            }
        }
    }
    val priorityCount = questions.count { it.prompt in saved }
    if (priorityCount > 0) {
        Text(if (priorityCount == 1) "1 question will appear first" else "$priorityCount questions will appear first",
            style=MaterialTheme.typography.labelMedium, color=colors.primary)
    }
    Button(onClick={ practice(questions.sortedByDescending { it.prompt in saved }) },enabled=canPractice,
        modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),
        colors=ButtonDefaults.buttonColors(containerColor=StudyBlue,contentColor=Color.White)) {
        Text(if (!canPractice) "Practice is busy" else if (questions.size == 1) "Practice 1 question"
            else "Practice " + questions.size + " questions")
    }
}
