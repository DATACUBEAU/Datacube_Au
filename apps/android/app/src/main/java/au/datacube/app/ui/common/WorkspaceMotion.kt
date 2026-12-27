package au.datacube.app.ui.common

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

// Animate the artwork only. The parent button retains its full touch target.
@Composable
internal fun Modifier.pressFeedback(source: MutableInteractionSource, squash: Boolean = false): Modifier {
    val down by source.collectIsPressedAsState()
    val pressure = animateFloatAsState(if (down) 1f else 0f,
        animationSpec = tween(if (down) 65 else 145), label = "press")
    return graphicsLayer {
        scaleX = 1f + pressure.value * (if (squash) .045f else -.11f)
        scaleY = 1f - pressure.value * .11f
    }
}

@Composable
internal fun StudySwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    Switch(checked = checked, onCheckedChange = onCheckedChange,
        interactionSource = source, modifier = Modifier.pressFeedback(source, squash = true))
}

@Composable
internal fun ActionGlyph(working: Boolean, description: String, icon: @Composable () -> Unit) {
    Crossfade(targetState = working, animationSpec = tween(130), label = "action-progress") { active ->
        if (active) CircularProgressIndicator(
            modifier = Modifier.size(20.dp).semantics { contentDescription = description },
            strokeWidth = 2.dp
        ) else icon()
    }
}

@Composable
internal fun ExtractionProgress(fraction: Float) {
    val progress = animateFloatAsState(
        targetValue = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(180), label = "extraction-progress")
    androidx.compose.material3.LinearProgressIndicator(
        progress = { progress.value }, modifier = Modifier.fillMaxWidth())
}
