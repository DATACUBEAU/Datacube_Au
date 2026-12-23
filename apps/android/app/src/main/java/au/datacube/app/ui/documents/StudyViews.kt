package au.datacube.app.ui.documents

import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import au.datacube.app.ui.common.AuRichResponse
import au.datacube.app.ui.common.AuResponseBlock
import au.datacube.app.ui.common.AuResponseParser

internal val StudyBlue = Color(0xFF0655D9)
private val palette = listOf(Color(0xFF2478E1), Color(0xFF13835D), Color(0xFF804ACB))

@Composable
internal fun StudyCover(title: String, eyebrow: String, caption: String, audio: Boolean) {
    Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF0966EE),
        Color(0xFF044CC8), Color(0xFF003EAF))), RoundedCornerShape(22.dp)).padding(16.dp)) {
        Canvas(Modifier.align(Alignment.CenterEnd).fillMaxWidth(.36f).aspectRatio(1f)) {
            val u = size.minDimension / 100f
            fun p(x: Float, y: Float) = Offset(x*u,y*u)
            val silver = listOf(Color(0xFF738DAF),Color.White,Color(0xFFCDDDED),Color(0xFF506B97))
            val steel = Brush.linearGradient(silver, p(12f,10f), p(70f,94f))
            drawOval(Color(0x40001353),p(5f,86f),Size(93*u,9*u))
            if (audio) {
                repeat(8) { i ->
                    drawPath(Path().apply {
                        moveTo(-12*u,(72+i)*u)
                        cubicTo(18*u,(31+i*2)*u,54*u,(109-i)*u,106*u,(52+i)*u)
                    },Color(0x6685F1FF),style=Stroke(.65f*u))
                }
                rotate(18f) {
                    drawArc(steel,180f,180f,false,p(10f,9f),Size(80*u,96*u),style=Stroke(9*u))
                    drawArc(Color(0xFF092C80),181f,177f,false,p(15f,15f),Size(70*u,84*u),style=Stroke(6*u))
                    for (x in listOf(16f,80f)) {
                        drawLine(steel,p(x,44f),p(x,70f),7*u,StrokeCap.Round)
                        drawOval(Brush.linearGradient(listOf(Color(0xFF87D4FF),Color(0xFF0054D9),Color(0xFF021F69)),
                            p(x-12,48f),p(x+10,83f)),p(x-14,46f),Size(32*u,45*u))
                        drawOval(Brush.linearGradient(silver,p(x-10,46f),p(x+14,88f)),p(x-6,48f),Size(26*u,42*u))
                        drawOval(Color(0x66FFFFFF),p(x-4,51f),Size(22*u,36*u),style=Stroke(1*u))
                    }
                }
            } else {
                drawLine(steel,p(5f,87f),p(95f,87f),6*u,StrokeCap.Round)
                drawPath(Path().apply {
                    moveTo(12*u,85*u); lineTo(16*u,21*u); quadraticBezierTo(16*u,14*u,23*u,14*u)
                    lineTo(72*u,14*u); quadraticBezierTo(79*u,14*u,79*u,21*u); lineTo(83*u,85*u)
                },steel,style=Stroke(4*u))
                repeat(5) { i ->
                    val x = 22f+12*i
                    val b = if (i == 4) p(96f,55f) else p(x,63f)
                    drawLine(Color(0xCCFFFFFF),p(x,15f),b,1.1f*u)
                    drawCircle(Brush.radialGradient(listOf(Color.White, if(i==4) Color(0xFF298FFF)
                        else Color(0xFFB1C6E2),Color(0xFF092563)),b-p(2f,2f),8*u),6*u,b)
                }
            }
        }
        Column(Modifier.fillMaxWidth(.64f).heightIn(min=116.dp),verticalArrangement=Arrangement.Center) {
            Text(eyebrow,color=Color.White,style=MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            Text(title,color=Color.White,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(caption,color=Color(0xFFDDEEFF),style=MaterialTheme.typography.bodySmall)
        }
    }
}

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
                    Icon(if (i == 0) Icons.Outlined.DeviceHub else Icons.Outlined.Notes,null,Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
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
        ConceptBranches(map?.first ?: title, topics.map { (label, children) ->
            val details = sections.firstOrNull { it.topic.equals(label, true) }?.details.orEmpty()
            label to children.ifEmpty {
                bold.findAll(details).map { it.groupValues[1] }.distinct().take(3).toList()
                    .ifEmpty { StudyFormat.terms(details, 3) }
            }
        })
        return
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.width(5.dp).height(30.dp).background(MaterialTheme.colorScheme.primary,CircleShape))
        Spacer(Modifier.width(10.dp))
        Text(title,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
    }
    if (take != null) {
        Row(Modifier.fillMaxWidth().background(StudyBlue.copy(alpha=.08f),RoundedCornerShape(14.dp)).padding(12.dp)) {
            Icon(Icons.Outlined.Bolt,null,tint=Color(0xFFEEAA16))
            Spacer(Modifier.width(6.dp))
            Column {
                Text("Key takeaway",fontWeight=FontWeight.Bold)
                MarkedText(take.details)
            }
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
        section.details.lines().filter { it.isNotBlank() }.forEach { line ->
            val value=line.trim().replaceFirst(Regex("""^[-*•]\s+"""),"")
            if (value.startsWith("$") || value.startsWith("\\[")) AuRichResponse(value)
            else Row { Text("•  ",color=MaterialTheme.colorScheme.primary); MarkedText(value) }
        }
    }
    if (summary != null) {
        Column(Modifier.fillMaxWidth().background(StudyBlue.copy(alpha=.07f),RoundedCornerShape(16.dp))
            .padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row { Icon(Icons.Outlined.MenuBook,null); Spacer(Modifier.width(8.dp)); Text("Summary",fontWeight=FontWeight.Bold) }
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

@Composable
private fun ConceptBranches(title: String, topics: List<Pair<String, List<String>>>) {
    if (topics.isEmpty()) return
    val wire = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.6f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxOf(maxWidth, (topics.size * 148).dp)
        val scroll = rememberScrollState()
        LaunchedEffect(scroll.maxValue) {
            if (scroll.maxValue in 1 until Int.MAX_VALUE) scroll.scrollTo(scroll.maxValue / 2)
        }
        Row(Modifier.horizontalScroll(scroll)) {
            Column(Modifier.width(width),horizontalAlignment=Alignment.CenterHorizontally) {
                Text(title,Modifier.widthIn(max=244.dp).background(StudyBlue.copy(alpha=.1f),RoundedCornerShape(16.dp))
                    .border(1.dp,StudyBlue.copy(alpha=.5f),RoundedCornerShape(16.dp)).padding(16.dp),
                    textAlign=TextAlign.Center, fontWeight=FontWeight.Bold)
                Canvas(Modifier.fillMaxWidth().height(40.dp)) {
                    val mid=size.width/2
                    drawLine(wire,Offset(mid,0f),Offset(mid,size.height/2),1.3.dp.toPx())
                    repeat(topics.size) { i ->
                        val x=(i+.5f)*size.width/topics.size
                        drawLine(wire,Offset(mid,size.height/2),Offset(x,size.height/2),1.3.dp.toPx())
                        drawLine(wire,Offset(x,size.height/2),Offset(x,size.height),1.3.dp.toPx())
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    topics.forEachIndexed { i, (topic, words) ->
                        val color = palette[i%palette.size]
                        Column(Modifier.weight(1f).padding(horizontal=5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                            Text(topic,Modifier.fillMaxWidth().background(color.copy(alpha=.12f),RoundedCornerShape(14.dp))
                                .border(1.dp,color.copy(alpha=.6f),RoundedCornerShape(14.dp)).padding(10.dp),
                                textAlign=TextAlign.Center,fontWeight=FontWeight.SemiBold)
                            words.forEach { term ->
                                Box(Modifier.height(14.dp).width(1.dp).background(wire))
                                Text(term,Modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.6f),
                                    RoundedCornerShape(12.dp)).padding(10.dp),textAlign=TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}
