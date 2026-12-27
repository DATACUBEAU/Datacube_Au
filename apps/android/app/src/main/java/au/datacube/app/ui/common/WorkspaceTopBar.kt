package au.datacube.app.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.runtime.State
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** High-contrast, compact floating navigation with real destinations. */
@Composable
fun WorkspaceTopBar(
    documentSelected: Boolean,
    onHome: () -> Unit,
    onDocuments: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onDiscs: () -> Unit = {},
    discsSelected: Boolean = false,
    workspacePill: State<Float>? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 5.dp,
            shadowElevation = 5.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            val accent = MaterialTheme.colorScheme.primaryContainer
            Row(
                Modifier.padding(6.dp).drawBehind {
                    val gap = 5.dp.roundToPx().toFloat()
                    val available = (size.width - gap).coerceAtLeast(0f)
                    val t = workspacePill?.value ?: if (documentSelected) 1f else 0f
                    val width = available * (.4f + .2f * t)
                    val start = (available * .4f + gap) * t
                    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - start - width else start
                    drawRoundRect(accent, Offset(x, 0f), Size(width, size.height), CornerRadius(size.height / 2))
                },
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                NavPill("AU", Icons.Outlined.Home, !documentSelected,
                    onHome, Modifier.weight(1f))
                NavPill("Documents", Icons.Outlined.Description, documentSelected,
                    onDocuments, Modifier.weight(1.5f).then(if(!documentSelected) Modifier.auTourTarget(TourTarget.DOCUMENTS) else Modifier))
            }
        }
        Surface(
            onClick = onSettings,
            modifier = if(!documentSelected) Modifier.auTourTarget(TourTarget.SETTINGS) else Modifier,
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 5.dp,
            shadowElevation = 5.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Box(
                Modifier.size(52.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.Settings,
                    contentDescription = "Settings",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun NavPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val textColor by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "navigation-label"
    )
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).semantics { this.selected = selected },
        shape = RoundedCornerShape(24.dp),
        color = Color.Transparent
    ) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(17.dp), tint = textColor)
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium,
                color = textColor, maxLines = 1)
        }
    }
}
