package au.datacube.app.ui.documents

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun StudyPanel(accent: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        color = if (accent) colors.primaryContainer.copy(alpha = .42f) else colors.surfaceContainer,
        border = BorderStroke(1.dp, if (accent) colors.primary.copy(alpha=.32f) else colors.outlineVariant.copy(alpha=.65f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
internal fun StudyHeading(icon: ImageVector, title: String) {
    Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(9.dp)) {
        Icon(icon, null, Modifier.size(22.dp), tint=MaterialTheme.colorScheme.primary)
        Text(title, style=MaterialTheme.typography.titleMedium, fontWeight=FontWeight.Bold)
    }
}

@Composable
internal fun StudyProgress(done: Int, total: Int, title: String, caption: String) {
    val fraction = done.toFloat() / total.coerceAtLeast(1)
    val progress by animateFloatAsState(fraction.coerceIn(0f,1f), label="Study progress")
    StudyPanel(accent=true) {
        Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(72.dp),contentAlignment=Alignment.Center) {
                CircularProgressIndicator(progress={ progress },modifier=Modifier.fillMaxSize(),
                    strokeWidth=6.dp,trackColor=MaterialTheme.colorScheme.primary.copy(alpha=.16f))
                Text("$done/$total", style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(title,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                Text(caption,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
