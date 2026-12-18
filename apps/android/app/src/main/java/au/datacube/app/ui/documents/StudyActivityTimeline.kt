package au.datacube.app.ui.documents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Displays only observed pipeline stages; the final item is active while work runs. */
@Composable
internal fun StudyActivityTimeline(steps: List<String>, working: Boolean) {
    if (steps.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val visibleSteps = steps.takeLast(24)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Hide activity details" else "Activity details")
        }
        if (!expanded) return@Column
        visibleSteps.forEachIndexed { index, step ->
            val isLast = index == visibleSteps.lastIndex
            val failed = step.startsWith("Failed:", ignoreCase = true)
            val color = if (failed) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    failed -> Icon(Icons.Outlined.ErrorOutline, contentDescription = "Failed",
                        tint = color, modifier = Modifier.size(16.dp))
                    working && isLast -> CircularProgressIndicator(
                        modifier = Modifier.size(14.dp), strokeWidth = 2.dp
                    )
                    !working && step.equals("Stopped", ignoreCase = true) ->
                        Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = "Stopped",
                            tint = color, modifier = Modifier.size(16.dp))
                    else -> Icon(Icons.Outlined.CheckCircle, contentDescription = "Completed",
                        tint = color, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(step, style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
    }
}
