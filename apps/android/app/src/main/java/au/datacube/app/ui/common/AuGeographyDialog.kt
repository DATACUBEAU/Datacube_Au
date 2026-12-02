package au.datacube.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import au.datacube.app.data.rag.AuGeographyLookup

@Composable
internal fun AuGeographyDialog(onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val url = AuGeographyLookup.searchUrl(query)
    DataCubeDialog(
        onDismissRequest = onClose,
        title = { Text("Explore geography") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Look up a public place for your studies. Google Maps opens externally and receives the place you enter. Internet may be required.")
                Text("Do not enter private addresses or personal information.")
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        if (it.length <= AuGeographyLookup.MAX_QUERY_LENGTH) query = it
                        failed = false
                    },
                    label = { Text("Public place or landmark") },
                    placeholder = { Text("e.g. Mount Kilimanjaro") },
                    singleLine = true
                )
                if (failed) Text("Could not open Maps. Try again when a browser is available.",
                    color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(enabled = url != null, onClick = {
                if (url != null) {
                    try {
                        uriHandler.openUri(url)
                        onClose()
                    } catch (_: IllegalArgumentException) {
                        failed = true
                    } catch (_: android.content.ActivityNotFoundException) {
                        failed = true
                    } catch (_: SecurityException) {
                        failed = true
                    }
                }
            }) { Text("Open Google Maps") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}
