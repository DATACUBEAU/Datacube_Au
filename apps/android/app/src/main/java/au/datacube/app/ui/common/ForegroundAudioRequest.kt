package au.datacube.app.ui.common

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import au.datacube.app.audio.AuAudioPlayback

/** Keep pending consent local to its screen/message. Navigating away discards
 * it; a newer podcast requires its own confirmation. */
@Composable
internal fun rememberForegroundAudioRequest(vararg owner: Any?): (() -> Unit) -> Unit {
    var pending by remember(*owner) { mutableStateOf<Pair<Any, () -> Unit>?>(null) }
    pending?.let { (ticket, action) ->
        DataCubeDialog(onDismissRequest = { pending = null },
            title = { Text("Pause podcast?") },
            text = { Text("A podcast is playing. Pause it to play this voice recording?") },
            confirmButton = { TextButton(onClick = {
                pending = null
                if (AuAudioPlayback.confirmPodcastPause(ticket)) action()
                else AuAudioPlayback.podcastTicket()?.let { pending = it to action }
            }) { Text("Pause and play") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Keep podcast playing") } })
    }
    return { action ->
        val ticket = AuAudioPlayback.podcastTicket()
        if (ticket == null) action() else pending = ticket to action
    }
}
