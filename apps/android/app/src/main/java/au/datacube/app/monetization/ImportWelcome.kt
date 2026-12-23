package au.datacube.app.monetization

import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import au.datacube.app.BuildConfig
import au.datacube.app.ui.common.DataCubeDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// Only the success signal crosses this boundary. No file name, image or text.
internal val LocalAttachmentImported = compositionLocalOf<() -> Unit> { {} }
internal fun interface WelcomeAd { fun show(): Boolean }

internal fun NativeAdSession.welcomeAllowed(account: String): Boolean =
    accountId == account && configuration.mode == AdServingMode.LIVE &&
        configuration.channel == DistributionAdChannel.current() &&
        configuration.provider != null && configuration.provider == configuration.channel.provider &&
        NativeAdPolicy.mayRequest(eligibility)

/** Scoped to the original foreground import. Never request a reward or delay file processing. */
@Composable
internal fun ImportWelcome(account: String, session: NativeAdSession?, finish: () -> Unit) {
    val activity = LocalContext.current.hostActivity()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val current by rememberUpdatedState(session)
    val done by rememberUpdatedState(finish)
    var ready by remember(account, activity) { mutableStateOf<Pair<NativeAdSession, WelcomeAd>?>(null) }

    fun active(owner: NativeAdSession): Boolean =
        current === owner && owner.welcomeAllowed(account) &&
            lifecycle.currentState == Lifecycle.State.RESUMED &&
            activity != null && !activity.isDestroyed && !activity.isFinishing && activity.online()

    LaunchedEffect(account, activity, lifecycle) {
        if (activity == null || BuildConfig.DEBUG || BuildConfig.NATIVE_APP_ID.isBlank()) {
            done()
            return@LaunchedEffect
        }
        val result = try {
            withTimeoutOrNull(4_000L) {
                val owner = snapshotFlow { current }.filterNotNull().first()
                if (!active(owner)) return@withTimeoutOrNull null
                AdStage.WELCOME_REQUEST.record()
                val ad = AdProvider.loadWelcome(activity) ?: return@withTimeoutOrNull null
                if (active(owner)) owner to ad else null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (result == null) {
            AdStage.WELCOME_UNAVAILABLE.record()
            done()
        } else {
            AdStage.WELCOME_READY.record()
            ready = result
            // Discard the prompt if the app pauses or this account loses its session.
            snapshotFlow { current }.first { it !== result.first }
            ready = null
            done()
        }
    }

    val (owner, ad) = ready ?: return
    if (owner !== session) return
    DataCubeDialog(
        onDismissRequest = {}, // The network controls dismissal of the ad itself.
        title = { Text("Welcome to DataCube AU", style = MaterialTheme.typography.titleLarge) },
        text = { Text("Your first upload is complete. You’ll only see this welcome message once.") },
        confirmButton = {
            Button(onClick = {
                if (ready == null) return@Button
                ready = null
                done()
                val shown = runCatching { active(owner) && ad.show() }.getOrDefault(false)
                if (shown) AdStage.WELCOME_SHOW.record() else AdStage.WELCOME_FAILED.record()
            }) { Text("Watch a welcome ad and continue") }
        }
    )
}
