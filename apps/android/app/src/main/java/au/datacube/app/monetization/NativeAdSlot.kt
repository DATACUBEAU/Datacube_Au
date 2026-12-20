package au.datacube.app.monetization

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive

internal data class NativeAdSession(
    val accountId: String,
    val configuration: NativeAdConfiguration,
    val router: NativeAdRouter,
    val eligibility: NativeAdEligibility
)

// Only the instrumentation host supplies a session. Release configuration is
// independently denied by NativeAdGate even if a session were supplied.
internal val LocalNativeAdSession = staticCompositionLocalOf<NativeAdSession?> { null }

@Composable
internal fun rememberNativeAd(placement: NativeAdPlacement, accountId: String?): NativeAdCreative? {
    val session = LocalNativeAdSession.current ?: return null
    if (accountId.isNullOrBlank() || session.accountId != accountId ||
        NativeAdGate.availability(session.configuration, placement, session.eligibility) != NativeAdAvailability.AVAILABLE) {
        return null
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val stage by lifecycle.currentStateFlow.collectAsState()
    if (!stage.isAtLeast(Lifecycle.State.RESUMED)) return null

    // One request per eligible screen session, outside lazy-list recycling.
    // A fresh state holder prevents the previous account/channel creative from
    // being drawn during the handoff to an asynchronous load.
    return key(session, placement, lifecycle) {
        val creative by produceState<NativeAdCreative?>(null) {
            val result = session.router.request(session.configuration, placement, session.eligibility)
            if (result is NativeAdRequestResult.Loaded) {
                try {
                    // Also release an asset returned by a provider after cancellation.
                    coroutineContext.ensureActive()
                    value = result.creative
                    awaitCancellation()
                } finally {
                    result.creative.close()
                }
            }
        }
        creative
    }
}

@Composable
internal fun NativeAdCard(creative: NativeAdCreative, onDismiss: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth(),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
        colors = androidx.compose.material3.CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Advertisement", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Dismiss advertisement")
                }
            }
            creative.Content()
        }
    }
}
