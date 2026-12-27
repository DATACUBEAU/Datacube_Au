package au.datacube.app.monetization

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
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
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.ensureActive

internal data class NativeAdSession(
    val accountId: String,
    val configuration: NativeAdConfiguration,
    val router: NativeAdRouter,
    val eligibility: NativeAdEligibility
) {
    internal val preloads = NativePreloads()
}

// No provider calls before the account, channel and consent checks complete.
internal val LocalNativeAdSession = staticCompositionLocalOf<NativeAdSession?> { null }

@Composable
internal fun rememberNativeAd(placement: NativeAdPlacement, accountId: String?): NativeAdCreative? {
    val session = LocalNativeAdSession.current ?: return null
    if (accountId.isNullOrBlank() || session.accountId != accountId) {
        LaunchedEffect(session, placement) { AdStage.ACCOUNT_MISMATCH.record(placement) }
        return null
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val stage by lifecycle.currentStateFlow.collectAsState()
    if (!stage.isAtLeast(Lifecycle.State.RESUMED)) return null

    if (NativeAdGate.availability(session.configuration, placement, session.eligibility) !=
        NativeAdAvailability.AVAILABLE) {
        LaunchedEffect(session, placement) { AdStage.GATE_BLOCKED.record(placement) }
        return null
    }

    // Keep retries outside lazy-list recycling and stop when the slot leaves composition.
    // A fresh state holder prevents the previous account/channel creative from
    // being drawn during the handoff to an asynchronous load.
    return key(session, placement, lifecycle) {
        val creative by produceState<NativeAdCreative?>(null) {
            var retryDelay = 60_000L
            while (true) {
                AdStage.REQUEST.record(placement)
                var result: NativeAdRequestResult = NativeAdRequestResult.UNAVAILABLE
                var received: NativeAdRequestResult? = null
                val timedOut: Boolean
                try {
                    val completed = kotlinx.coroutines.withTimeoutOrNull(30_000L) {
                        received = session.preloads.take(session, placement)
                        true
                    }
                    timedOut = completed == null
                    if (completed == true) {
                        result = received ?: NativeAdRequestResult.UNAVAILABLE
                        received = null
                    }
                } finally {
                    (received as? NativeAdRequestResult.Loaded)?.creative?.close()
                }
                if (timedOut) AdStage.REQUEST_TIMEOUT.record(placement)
                val loaded = result as? NativeAdRequestResult.Loaded
                if (loaded != null) {
                    try {
                        coroutineContext.ensureActive()
                        AdStage.RECEIVED.record(placement)
                        value = loaded.creative
                        // Normally suspended until disposal. A bind error can resume the retry loop.
                        loaded.creative.awaitBindingFailure()
                    } finally {
                        loaded.creative.close()
                    }
                } else if (result != NativeAdRequestResult.UNAVAILABLE) {
                    value = null
                    break
                }
                // No paid creative means no card. Retry only while this slot is active.
                value = null
                if (session.configuration.mode != AdServingMode.LIVE && retryDelay > 60_000L) break
                kotlinx.coroutines.delay(retryDelay)
                retryDelay = (retryDelay * 2).coerceAtMost(300_000L)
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
                Box(Modifier.weight(1f)) {
                    Text("Advertisement", modifier = Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest,
                            androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Dismiss advertisement")
                }
            }
            key(creative) { creative.Content() }
        }
    }
}
