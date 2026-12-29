package au.datacube.app.ui.common

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Capture only the diagram, not the surrounding chat. Allocate a bitmap only on demand. */
@Composable
internal fun AuDiagramInspector(title: String, paperWidth: Dp = 0.dp, content: @Composable () -> Unit) {
    var expanded by remember(title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        if (paperWidth > 0.dp) {
            DiagramViewport(paperWidth, Modifier.fillMaxWidth().height(376.dp), content)
        } else content()
        TextButton(onClick={expanded=true}) { Text("Expand diagram") }
    }
    if (expanded) Dialog(onDismissRequest={expanded=false},properties=DialogProperties(usePlatformDefaultWidth=false)) {
        val context=LocalContext.current
        val scope=rememberCoroutineScope()
        val layer=rememberGraphicsLayer()
        var saving by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<String?>(null) }
        var pending by remember { mutableStateOf<Bitmap?>(null) }
        DisposableEffect(Unit) { onDispose { pending?.recycle(); pending=null } }
        val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
            val bitmap=pending
            pending=null
            if(uri==null || bitmap==null) {
                bitmap?.recycle();saving=false
            } else scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        requireNotNull(context.contentResolver.openOutputStream(uri,"w")).use {
                            check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                        }
                    }
                    result="Diagram saved as PNG."
                } catch(cancelled:CancellationException) { throw cancelled }
                catch(_:Exception) { result="Could not save the diagram." }
                finally { bitmap.recycle();saving=false }
            }
        }
        Surface(Modifier.fillMaxWidth(.96f).fillMaxHeight(.90f),shape=RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style=MaterialTheme.typography.titleMedium,
                        maxLines=1, overflow=TextOverflow.Ellipsis)
                    TextButton(onClick={expanded=false}) { Text("Close") }
                }
                DiagramViewport(paperWidth, Modifier.weight(1f).fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().drawWithContent {
                        layer.record { this@drawWithContent.drawContent() }
                        drawLayer(layer)
                    }.background(MaterialTheme.colorScheme.surface).padding(10.dp)) { content() }
                }
                TextButton(enabled=!saving,onClick={
                    saving=true
                    scope.launch {
                        try {
                            val pixels=layer.size.width.toLong()*layer.size.height
                            require(pixels in 1L..4_000_000L) { "Diagram exceeds the image export limit." }
                            pending=layer.toImageBitmap().asAndroidBitmap()
                            save.launch("AU-diagram.png")
                        } catch(cancelled:CancellationException) { throw cancelled }
                        catch(_:Exception) {
                            pending?.recycle();pending=null;saving=false;result="Could not prepare the diagram image."
                        }
                    }
                }) { Text(if(saving) "Preparing…" else "Save PNG") }
                result?.let { Text(it,style=MaterialTheme.typography.labelSmall) }
            }
        }
    }
}
