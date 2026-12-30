package au.datacube.app.ui.documents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
private fun ForecastBand.tint(): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.45f
    return when (this) {
        ForecastBand.HIGH -> if (dark) Color(0xFF38ED99) else Color(0xFF00683C)
        ForecastBand.MEDIUM -> if (dark) Color(0xFFFFD84D) else Color(0xFF805D00)
        ForecastBand.LOW -> if (dark) Color(0xFFC1CDDC) else Color(0xFF536173)
    }
}

@Composable
private fun EvidenceRing(percent: Int, tint: Color) {
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val diameterDp = (76f * LocalDensity.current.fontScale.coerceIn(1f, 2f)).dp
    Box(Modifier.size(diameterDp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize().padding(4.dp)) {
            val stroke = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
            val diameter = size.minDimension
            val origin = androidx.compose.ui.geometry.Offset(
                (size.width - diameter) / 2, (size.height - diameter) / 2)
            drawCircle(tint.copy(alpha = 0.07f))
            drawCircle(track, style = stroke)
            if (percent == 100) drawCircle(tint, style = stroke)
            else if (percent > 0) drawArc(tint, -90f, percent * 3.6f, false,
                topLeft = origin, size = androidx.compose.ui.geometry.Size(diameter, diameter), style = stroke)
        }
        Text("$percent%", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun ForecastSheet(topics: List<ExamTopic>, paperCount: Int) {
    val colors = MaterialTheme.colorScheme
    var selected by remember(topics) { mutableIntStateOf(0) }
    var page by remember(topics) { mutableIntStateOf(0) }
    var explain by remember { mutableStateOf(false) }
    val largeText = LocalDensity.current.fontScale > 1.15f
    Row(Modifier.fillMaxWidth().clickable { explain = !explain }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("Prediction score", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        if (!largeText) ForecastBand.values().forEach { band ->
            Text("● " + band.label, Modifier.padding(start = 8.dp), color = band.tint(),
                style = MaterialTheme.typography.labelMedium)
        }
        Icon(Icons.Outlined.Info, if (explain) "Hide scoring" else "Explain scoring",
            Modifier.padding(start = 6.dp).size(18.dp))
    }
    Text(if (paperCount == 0) "Based on your notes alone. Scores show evidence, not exam odds."
        else "Scores reflect your notes and past papers, not exam odds.",
        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    AnimatedVisibility(visible = explain) {
        Text("Each topic earns points for up to six different passages, headings and concept type. " +
            "Each matching past paper adds 15 points. The ring shows the share of possible points. " +
            "High starts at 70%, medium at 40%.", style = MaterialTheme.typography.bodySmall)
    }
    PageControls(page, topics.size) { page = it; selected = it * 12 }
    topics.indices.drop(page * 12).take(12).forEach { i ->
        val item = topics[i]
        val open = selected == i
        val percent = item.evidencePercent(paperCount)
        val band = ForecastBand.forPercent(percent)
        val tint = band.tint()
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
            color = colors.surfaceContainer,
            border = BorderStroke(1.dp, if (open) colors.primary.copy(alpha = 0.62f) else colors.outlineVariant)) {
            Column {
                Row(Modifier.fillMaxWidth().semantics {
                    stateDescription = if (open) "Expanded" else "Collapsed"
                }.clickable { selected = if (open) -1 else i }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!largeText) EvidenceRing(percent, tint)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (largeText) EvidenceRing(percent, tint)
                        Text(item.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                        Text(band.label + " likelihood", color = tint, style = MaterialTheme.typography.labelLarge)
                        Text(item.angle, style = MaterialTheme.typography.bodyMedium)
                    }
                    Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        if (open) "Hide evidence" else "Show evidence", Modifier.align(Alignment.Top))
                }
                AnimatedVisibility(visible = open) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HorizontalDivider()
                        Text(if (i == 0) "Why this ranks first" else "Why this score",
                            color = colors.primary, fontWeight = FontWeight.SemiBold)
                        Text(listOfNotNull(item.kind, if (item.heading) "Heading" else null,
                            if (item.occurrences == 1) "1 passage" else "${item.occurrences} distinct passages",
                            if (paperCount > 0) "${item.papers.size}/$paperCount past papers" else null)
                            .joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        Text(item.page?.let { "Page $it" } ?: "Source passage",
                            color = colors.primary, fontWeight = FontWeight.SemiBold)
                        val start = item.evidence.indexOf(item.name, ignoreCase = true)
                        Text(buildAnnotatedString {
                            append(item.evidence)
                            if (start >= 0) addStyle(SpanStyle(background = colors.primaryContainer,
                                color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold),
                                start, start + item.name.length)
                        }, style = MaterialTheme.typography.bodyMedium)
                        if (item.papers.isNotEmpty()) Text("Mentioned in " + item.papers.joinToString(),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
