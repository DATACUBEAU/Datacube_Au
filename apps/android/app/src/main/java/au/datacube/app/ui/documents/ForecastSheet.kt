package au.datacube.app.ui.documents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun ForecastSheet(topics: List<ExamTopic>, paperCount: Int) {
    val colors = MaterialTheme.colorScheme
    var selected by remember(topics) { mutableIntStateOf(-1) }
    var page by remember(topics) { mutableIntStateOf(0) }
    StudyPanel(accent = true) {
        StudyHeading(Icons.Outlined.Layers, "Exam focus")
        Text(if (paperCount == 0) "Ranked by headings and recurring ideas in your notes."
            else "Ranked by the evidence in your notes and how many past papers mention each topic.")
        Text("Revision priorities, not exam probabilities.", style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant)
    }
    PageControls(page, topics.size) { page = it; selected = -1 }
    topics.indices.drop(page * 12).take(12).forEach { i ->
        val item = topics[i]
        val open = selected == i
        StudyPanel {
            Row(Modifier.fillMaxWidth().clickable { selected = if (open) -1 else i }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = CircleShape, color = colors.primaryContainer) {
                    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        Text((i + 1).toString(), fontWeight = FontWeight.Bold)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(item.name, fontWeight = FontWeight.Bold, color = colors.primary,
                        style = MaterialTheme.typography.titleMedium)
                    Text(listOfNotNull(item.kind, if (item.heading) "Heading" else null,
                        if (item.occurrences > 1) "${item.occurrences} distinct passages" else null,
                        if (item.papers.isNotEmpty()) "${item.papers.size}/$paperCount papers" else null)
                        .joinToString(" · "), style = MaterialTheme.typography.labelMedium)
                }
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    if (open) "Hide evidence" else "Show evidence")
            }
            Text(item.angle, style = MaterialTheme.typography.bodyMedium)
            AnimatedVisibility(visible = open) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider()
                    Text(item.page?.let { "Source · Page $it" } ?: "Source passage",
                        color = colors.primary, fontWeight = FontWeight.SemiBold)
                    val start = item.evidence.indexOf(item.name, ignoreCase = true)
                    Text(buildAnnotatedString {
                        append(item.evidence)
                        if (start >= 0) addStyle(SpanStyle(background = colors.primaryContainer,
                            color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold),
                            start, start + item.name.length)
                    })
                    if (item.papers.isNotEmpty()) Text("Topic mentioned in " + item.papers.joinToString(),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
