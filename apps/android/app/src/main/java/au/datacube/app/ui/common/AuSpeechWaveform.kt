package au.datacube.app.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal fun speechTimeLabel(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000L
    val minutes = seconds / 60L
    return if (minutes >= 60) "${minutes/60}:" + (minutes%60).toString().padStart(2,'0') + ":" + (seconds%60).toString().padStart(2,'0')
    else "$minutes:" + (seconds%60).toString().padStart(2,'0')
}

/** Real sampled audio timeline: a tap selects time; drag previews then seeks once.
 * Vertical distance from the drag origin slows scrubbing for long recordings. */
@Composable
internal fun AuSpeechWaveform(levels: List<Float>, positionMs: Long, durationMs: Long,
    enabled: Boolean, modifier: Modifier = Modifier, onSeek: (Long) -> Unit) {
    var scrub by remember { mutableStateOf<Float?>(null) }
    val actual = if (durationMs > 0) (positionMs.toDouble()/durationMs).toFloat().coerceIn(0f,1f) else 0f
    val fraction = scrub ?: actual
    val latestDuration by rememberUpdatedState(durationMs)
    val latestSeek by rememberUpdatedState(onSeek)
    val latestFraction by rememberUpdatedState(actual)
    val accent = MaterialTheme.colorScheme.primary
    val remaining = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.35f)
    val actionable = enabled && durationMs > 0
    Column(modifier) {
        val input = if (!actionable) Modifier else Modifier
            .semantics {
                contentDescription = "Audio timeline"
                progressBarRangeInfo = ProgressBarRangeInfo(fraction,0f..1f)
                setProgress { value ->
                    latestSeek((latestDuration * value.coerceIn(0f,1f)).toLong()); true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    latestSeek((latestDuration * (offset.x/size.width.coerceAtLeast(1)).coerceIn(0f,1f)).toLong())
                }
            }
            .pointerInput(Unit) {
                var origin = 0f
                var value = 0f
                var dragDuration = 0L
                detectDragGestures(
                    onDragStart = { point ->
                        origin = point.y
                        value = latestFraction
                        dragDuration = latestDuration
                        scrub = value
                    },
                    onDragEnd = {
                        latestSeek((dragDuration*value).toLong()); scrub = null
                    },
                    onDragCancel = { scrub = null }
                ) { change, amount ->
                    val distance = abs(change.position.y-origin)/density
                    val scale = when { distance > 96f -> .01f; distance > 40f -> .10f; else -> 1f }
                    value = (value + amount.x/size.width.coerceAtLeast(1)*scale).coerceIn(0f,1f)
                    scrub = value
                    change.consume()
                }
            }
        Canvas(Modifier.fillMaxWidth().height(44.dp).then(input)) {
            if (levels.isNotEmpty()) {
                val count = minOf(levels.size,72)
                val spacing = size.width/count
                repeat(count) { index ->
                    val amplitude = levels[index*levels.size/count].coerceIn(0f,1f)
                    val height = size.height*.75f*amplitude.coerceAtLeast(.065f)
                    val x = (index+.5f)*spacing
                    drawLine(if ((index+.5f)/count <= fraction) accent else remaining,
                        Offset(x,center.y-height/2),Offset(x,center.y+height/2),
                        strokeWidth=(spacing*.52f).coerceAtLeast(1f),cap=StrokeCap.Round)
                }
            } else if (durationMs > 0) {
                // Unsupported PCM formats get an honest progress line, not fake amplitudes.
                drawLine(remaining,Offset(0f,center.y),Offset(size.width,center.y),strokeWidth=2.dp.toPx(),cap=StrokeCap.Round)
                drawLine(accent,Offset(0f,center.y),Offset(size.width*fraction,center.y),strokeWidth=2.dp.toPx(),cap=StrokeCap.Round)
            }
            if (actionable) {
                val x = (size.width*fraction).coerceIn(1f,(size.width-1f).coerceAtLeast(1f))
                drawLine(accent.copy(alpha=.85f),Offset(x,center.y-size.height*.42f),Offset(x,center.y+size.height*.42f),strokeWidth=1.5.dp.toPx(),cap=StrokeCap.Round)
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Text(speechTimeLabel((durationMs*fraction).toLong()),style=MaterialTheme.typography.labelSmall)
            Text(speechTimeLabel(durationMs),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
