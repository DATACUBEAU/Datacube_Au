package au.datacube.app.ui.documents

import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import au.datacube.app.ui.common.AuDiagramInspector
import au.datacube.app.ui.common.AuRichResponse
import au.datacube.app.ui.common.AuResponseBlock
import au.datacube.app.ui.common.AuResponseParser

internal val StudyBlue = Color(0xFF0655D9)
private val palette = listOf(Color(0xFF2478E1), Color(0xFF13835D), Color(0xFF804ACB))

@Composable
internal fun StudySwitcher(labels: List<String>, index: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.5f),
        CircleShape).padding(3.dp)) {
        labels.forEachIndexed { i, label ->
            val active = i == index
            Surface(selected=active,onClick={ onSelect(i) },modifier=Modifier.weight(1f),
                shape=CircleShape,color=if(active) StudyBlue else Color.Transparent,
                contentColor=if(active) Color.White else MaterialTheme.colorScheme.onSurface) {
                Row(Modifier.heightIn(min=46.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.Center) {
                    Text(label,style=MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private val bold = Regex("""\*\*([^*\n]+)\*\*""")
@Composable
private fun MarkedText(raw: String) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val mark = if(dark) Color(0xFF6D5207) else Color(0xFFFFE98F)
    val ink = if(dark) Color.White else Color(0xFF281D00)
    Text(buildAnnotatedString {
        var start = 0
        bold.findAll(raw).forEach { m ->
            append(raw.substring(start,m.range.first))
            withStyle(SpanStyle(color=ink,background=mark,fontWeight=FontWeight.SemiBold)) { append(m.groupValues[1]) }
            start=m.range.last+1
        }
        append(raw.substring(start))
    },style=MaterialTheme.typography.bodyLarge)
}

@Composable
internal fun NoteSheet(sections: List<GeneratedStudySection>, name: String, diagram: Boolean, block: String?) {
    val intro = sections.firstOrNull()?.takeIf { it.topic.isBlank() || it.topic.endsWith("summary",true) }
    val summary = sections.lastOrNull { it.topic.equals("Summary", true) && it !== intro }
    val take = sections.firstOrNull { it.topic.equals("Key takeaway",true) } ?: intro
    val body = sections.filter { it !== summary && it !== take && it !== intro }
    val title = intro?.topic?.takeIf { it.isNotBlank() } ?: name.substringBeforeLast('.')
    if (diagram) {
        val map = remember(block) { block?.let { studyMap(it) } }
        if (map == null && block != null) {
            AuRichResponse(block)
            return
        }
        val topics = map?.second ?: body.ifEmpty { sections }.map { section ->
            section.topic.ifBlank { "Key terms" } to emptyList<String>()
        }
        val root = map?.first ?: take?.details?.substringBefore('\n')?.takeIf {
            it.length in 1..150 && topics.any { topic -> topic.first.equals(title, true) }
        }?.replace("**", "") ?: title
        val branches = topics.map { (label, children) ->
            val details = sections.firstOrNull { it.topic.equals(label, true) }?.details.orEmpty()
            val terms = children.ifEmpty {
                bold.findAll(details).map { it.groupValues[1] }.distinct().take(3).toList()
            }
            // Preserve a complete explanation when the model supplied no emphasized terms.
            val preview = details.lineSequence().firstOrNull { it.isNotBlank() }
                ?.trim()?.removePrefix("- ")?.takeIf { it.isNotBlank() }
            ConceptBranch(label, terms.ifEmpty { listOfNotNull(preview) }, details)
        }
        if (branches.isNotEmpty()) {
            Text("Pinch to zoom · Tap a topic to explore", style = MaterialTheme.typography.bodySmall)
            key(root, branches) {
                AuDiagramInspector(root, paperWidth = (branches.size * 164 + 20).dp) {
                    ConceptBranches(root, branches)
                }
            }
        } else Text("No topics available yet.")
        return
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.width(5.dp).height(30.dp).background(MaterialTheme.colorScheme.primary,CircleShape))
        Spacer(Modifier.width(10.dp))
        Text(title,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
    }
    if (take != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Key takeaway", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            MarkedText(take.details)
        }
    }
    if (intro != null && intro !== take) MarkedText(intro.details)
    body.forEachIndexed { i, section ->
        val accent = palette[i%palette.size]
        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.5f))
        Row(Modifier.background(accent.copy(alpha=.13f),RoundedCornerShape(18.dp)).padding(6.dp,5.dp,12.dp,5.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).background(accent,CircleShape),contentAlignment=Alignment.Center) {
                Text((i+1).toString(),color=Color.White,style=MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.width(8.dp))
            Text(section.topic,fontWeight=FontWeight.Bold)
        }
        val lines = section.details.lines().filter { it.isNotBlank() }
        var expanded by remember(section) { mutableStateOf(false) }
        val rich = lines.any { it.count { ch -> ch == '|' } >= 2 }
        if (rich) {
            AuRichResponse(section.details)
        } else {
            val visible = if (expanded || lines.size <= 2) lines else lines.take(1)
            visible.forEach { line ->
                val value = line.trim().replaceFirst(Regex("""^[-*•]\s+"""), "")
                if (value.startsWith("$") || value.startsWith("\\[")) AuRichResponse(value)
                else Row { Text("•  ",color=MaterialTheme.colorScheme.primary); MarkedText(value) }
            }
            if (lines.size > 2) TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Show less" else "More detail")
            }
        }
    }
    if (summary != null) {
        Column(Modifier.fillMaxWidth().background(StudyBlue.copy(alpha=.07f),RoundedCornerShape(16.dp))
            .padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Summary", fontWeight = FontWeight.Bold)
            MarkedText(summary.details)
        }
    }
}

// Adapt validated AU trees to the study layout. Keep the existing renderer for deeper diagrams.
internal fun studyMap(block: String): Pair<String, List<Pair<String, List<String>>>>? {
    val tree = AuResponseParser.parse(block).filterIsInstance<AuResponseBlock.Tree>().singleOrNull()
        ?: return null
    val nodes = tree.scene.nodes
    if (nodes.any { it.depth > 2 }) return null
    return nodes.first().title to nodes.filter { it.depth == 1 }.map { child ->
        child.title to nodes.filter { it.parent == child.id }.map { it.title }
    }
}

private data class ConceptBranch(val label: String, val terms: List<String>, val explanation: String)

@Composable
private fun ConceptBranches(title: String, topics: List<ConceptBranch>) {
    val wire = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .6f)
    var selected by remember(topics) { mutableStateOf<ConceptBranch?>(null) }
    selected?.let { topic ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(topic.label, maxLines = 3) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (topic.explanation.isNotBlank()) AuRichResponse(topic.explanation)
                    else {
                        Text(title, style = MaterialTheme.typography.labelLarge)
                        topic.terms.forEach { Text("• $it") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Done") } }
        )
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, Modifier.widthIn(max = 316.dp).background(StudyBlue.copy(alpha = .1f), RoundedCornerShape(16.dp))
            .border(1.dp, StudyBlue.copy(alpha = .5f), RoundedCornerShape(16.dp)).padding(14.dp),
            textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val mid = size.width / 2
            val gap = size.width / topics.size
            drawLine(wire, Offset(mid, 0f), Offset(mid, size.height / 2), 1.5.dp.toPx())
            drawLine(wire, Offset(gap / 2, size.height / 2),
                Offset(size.width - gap / 2, size.height / 2), 1.5.dp.toPx())
            topics.indices.forEach { i ->
                val x = (i + .5f) * gap
                drawLine(wire, Offset(x, size.height / 2), Offset(x, size.height), 1.5.dp.toPx())
            }
        }
        Row(Modifier.fillMaxWidth()) {
            topics.forEachIndexed { i, topic ->
                val color = palette[i % palette.size]
                Column(Modifier.weight(1f).padding(horizontal = 5.dp)
                    .clickable(onClickLabel = "Explore ${topic.label}") { selected = topic },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(topic.label, Modifier.fillMaxWidth().background(color.copy(alpha = .12f), RoundedCornerShape(14.dp))
                        .border(1.dp, color.copy(alpha = .6f), RoundedCornerShape(14.dp)).padding(12.dp),
                        textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
                    topic.terms.forEach { term ->
                        Box(Modifier.height(12.dp).width(1.dp).background(wire))
                        Text(term, Modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f),
                            RoundedCornerShape(12.dp)).padding(10.dp), textAlign = TextAlign.Center,
                            maxLines = 5, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
