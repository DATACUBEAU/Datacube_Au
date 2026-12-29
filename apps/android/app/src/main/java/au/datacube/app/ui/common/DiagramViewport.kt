package au.datacube.app.ui.common

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
internal fun DiagramViewport(minPaperWidth: Dp, modifier: Modifier, content: @Composable () -> Unit) {
    var frame by remember { mutableStateOf(IntSize.Zero) }
    var paper by remember { mutableStateOf(IntSize.Zero) }
    val bounds = remember(frame, paper) {
        if (frame.width > 0 && frame.height > 0 && paper.width > 0 && paper.height > 0)
            DiagramBounds(frame.width, frame.height, paper.width, paper.height) else null
    }
    var camera by remember(bounds) { mutableStateOf(bounds?.fit ?: DiagramCamera(1f)) }
    fun step(factor: Float) {
        bounds?.let { camera = it.move(camera, factor, it.width / 2f, it.height / 2f) }
    }
    Column(modifier) {
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().onSizeChanged { frame = it }
            .pointerInput(bounds) {
                val area = bounds ?: return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var dragging = false
                    var travel = Offset.Zero
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val fingers = event.changes.count { it.pressed }
                        if (fingers == 0) break
                        val delta = event.calculatePan()
                        val zoom = event.calculateZoom()
                        val focus = event.calculateCentroid(useCurrent = false)
                        if (focus == Offset.Unspecified) continue
                        travel += delta
                        val next = area.move(camera, zoom, focus.x, focus.y, delta.x, delta.y)
                        // Leave taps to nodes and unzoomed single-finger swipes to the study page.
                        if (fingers >= 2 || (travel.getDistance() > viewConfiguration.touchSlop && next != camera))
                            dragging = true
                        if (dragging) {
                            camera = next
                            event.changes.forEach { it.consume() }
                        }
                    } while (true)
                }
            }) {
            Box(Modifier.layout { measurable, constraints ->
                val w = constraints.maxWidth
                val h = constraints.maxHeight
                val child = measurable.measure(Constraints.fixedWidth(maxOf(w, minPaperWidth.roundToPx())))
                layout(w, h) {
                    child.placeWithLayer(0, 0) {
                        val view = camera
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = view.scale
                        scaleY = view.scale
                        translationX = (w - child.width * view.scale) / 2f + view.x
                        translationY = (h - child.height * view.scale) / 2f + view.y
                    }
                }
            }.onSizeChanged { paper = it }) { content() }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { step(1f / 1.5f) }, enabled = bounds != null && camera.scale > bounds.fit.scale,
                modifier = Modifier.semantics { contentDescription = "Zoom out" }) { Text("−", style = MaterialTheme.typography.titleLarge) }
            Text(String.format(Locale.ROOT, "%.1f×", camera.scale / (bounds?.fit?.scale ?: 1f)), style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = { step(1.5f) }, enabled = bounds != null && camera.scale < bounds.maxScale,
                modifier = Modifier.semantics { contentDescription = "Zoom in" }) { Text("+", style = MaterialTheme.typography.titleLarge) }
            TextButton(onClick = { bounds?.let { camera = it.fit } }) { Text("Fit") }
        }
    }
}
