package au.datacube.app.ui.documents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
    var expanded by remember(raw) { mutableStateOf(false) }
    var saved by remember(documentId,raw) { mutableStateOf(setOf<String>()) }
    var detail by remember(raw) { mutableIntStateOf(-1) }
    if (ranked.isNotEmpty()) {
        val top = ranked.first()
        StudyCover(top.first, "Study first", "Based on your study material", false)
        Text("Topic priorities", style=MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold)
        ranked.forEachIndexed { i, (title, explanation) ->
            val high = i < (ranked.size+1)/2
            val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
            val tint = if(high) MaterialTheme.colorScheme.primary else if(dark) Color(0xFFFFCA72) else Color(0xFF945400)
            Surface(onClick={ detail=if (detail == i) -1 else i }, enabled=explanation.isNotBlank(),
                color=Color.Transparent, modifier=Modifier.fillMaxWidth()) {
                Row(Modifier.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                    Surface(shape=CircleShape,color=tint.copy(alpha=.13f)) {
                        Text(if(high) "High" else "Medium",Modifier.padding(16.dp,5.dp),
                            style=MaterialTheme.typography.labelLarge,color=tint)
                    }
                }
            }
            if (detail == i && explanation.isNotBlank()) Text(explanation)
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.6f))
        }
        Text("Priorities follow the suggested study order. Exam questions may differ.",
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    } else au.datacube.app.ui.common.AuRichResponse(raw)
    if (questions.isEmpty()) return
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(if (questions.first().topic == "From the text") "Review questions" else "Likely questions",
            Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
        if (questions.size>2) TextButton(onClick={ expanded=!expanded }) {
            Text(if(expanded) "Show less" else "View all (" + questions.size + ")")
        }
    }
    questions.take(if (expanded) questions.size else 2).forEach { question ->
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(question.prompt,fontWeight=FontWeight.SemiBold)
                Text(question.page?.let { "Notes · p. $it" } ?: "Document passage",
                    color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
            }
            val marked = question.prompt in saved
            IconToggleButton(checked=marked,onCheckedChange={
                saved=if(it) saved+question.prompt else saved-question.prompt
            }) {
                Icon(if(marked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                    if(marked) "Remove bookmark" else "Bookmark question",
                    tint=if(marked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
        }
        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
    }
    Button(onClick={ practice(questions.sortedByDescending { it.prompt in saved }) }, enabled=canPractice,
        modifier=Modifier.fillMaxWidth().heightIn(min=54.dp), shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        colors=ButtonDefaults.buttonColors(containerColor=StudyBlue,contentColor=Color.White)) {
        Text(if (!canPractice) "Practice is busy" else if (questions.size == 1) "Practice 1 question"
            else "Practice " + questions.size + " questions")
    }
}
