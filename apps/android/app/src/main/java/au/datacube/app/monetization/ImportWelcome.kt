package au.datacube.app.monetization

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import au.datacube.app.ui.common.DataCubeDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val WAIT_MS = 15_000L

// Only the success signal crosses this boundary. No file name, image or text.
internal val LocalAttachmentImported = compositionLocalOf<() -> Unit> { {} }
internal fun interface WelcomeAd {
    fun show(displayed: Runnable, failed: Runnable)
}

internal class WelcomeHistory(private val prefs: SharedPreferences, val account: String) {
    private val doneKey = "welcome_import_v1_" + account
    private val pendingKey = "welcome_pending_v1_" + account
    var displayed by mutableStateOf(prefs.getBoolean(doneKey, false))
        private set
    var pending by mutableStateOf(prefs.getBoolean(pendingKey, false))
        private set

    fun markPending() {
        if (displayed || pending) return
        prefs.edit().putBoolean(pendingKey, true).apply()
        pending = true
    }

    fun confirmDisplay() {
        prefs.edit().putBoolean(doneKey, true).remove(pendingKey).apply()
        displayed = true
        pending = false
    }
}

internal fun NativeAdSession.welcomeAllowed(account: String): Boolean =
    accountId == account && configuration.mode == AdServingMode.LIVE &&
        configuration.channel == DistributionAdChannel.current() &&
        configuration.provider != null && configuration.provider == configuration.channel.provider &&
        NativeAdPolicy.mayRequest(eligibility)

// The interstitial can pause the Activity. Keep the receipt independent of the
// foreground session and tied only to the account that started this attempt.
private fun displayOnce(ticket: WelcomeTicket<WelcomeAd>, history: WelcomeHistory, failed: () -> Unit) {
    val ad = ticket.take(SystemClock.elapsedRealtime()) ?: return failed()
    val main = Handler(Looper.getMainLooper())
    val timeout = Runnable {
        if (ticket.resolve()) {
            AdStage.WELCOME_FAILED.record()
            failed()
        }
    }
    val success = Runnable {
        if (ticket.resolve()) {
            main.removeCallbacks(timeout)
            main.post {
                history.confirmDisplay()
                AdStage.WELCOME_SHOW.record()
            }
        }
    }
    val failure = Runnable {
        if (ticket.resolve()) {
            main.removeCallbacks(timeout)
            main.post {
                AdStage.WELCOME_FAILED.record()
                failed()
            }
        }
    }
    main.postDelayed(timeout, WAIT_MS)
    try {
        ad.show(success, failure)
    } catch (_: Exception) {
        failure.run()
    }
}

@Composable
internal fun ImportWelcome(
    history: WelcomeHistory, session: NativeAdSession?, preload: Boolean,
    requested: Boolean, finish: () -> Unit
) {
    val activity = LocalContext.current.hostActivity() ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val done by rememberUpdatedState(finish)
    if (history.displayed) {
        if (requested) SideEffect { done() }
        return
    }
    key(history, activity, adPrivacyRevision) {
        val owner = session?.takeIf { it.welcomeAllowed(history.account) }
        val current by rememberUpdatedState(owner)
        val needed by rememberUpdatedState(preload || requested)
        var ticket by remember { mutableStateOf<WelcomeTicket<WelcomeAd>?>(null) }
        var showing by remember { mutableStateOf(false) }

        fun active(): Boolean = current != null && lifecycle.currentState == Lifecycle.State.RESUMED &&
            !activity.isDestroyed && !activity.isFinishing && activity.online()

        // One loader shared by prefetch and the upload prompt. A system picker
        // may pause AU. Retain a fresh creative but recheck eligibility on return.
        LaunchedEffect(showing) {
            if (showing) return@LaunchedEffect
            var backoff = 30_000L
            while (true) {
                val saved = ticket
                if (saved != null) {
                    delay(saved.remaining(SystemClock.elapsedRealtime()))
                    if (ticket === saved) ticket = null
                }
                snapshotFlow { needed && current != null }.first { it }
                if (!active()) {
                    delay(1_000L)
                    continue
                }
                AdStage.WELCOME_REQUEST.record()
                val loaded = try {
                    withTimeoutOrNull(WAIT_MS) { AdProvider.loadWelcome(activity) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (loaded != null) {
                    ticket = WelcomeTicket(loaded, SystemClock.elapsedRealtime())
                    backoff = 30_000L
                    AdStage.WELCOME_READY.record()
                } else {
                    AdStage.WELCOME_UNAVAILABLE.record()
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(300_000L)
                }
            }
        }

        // Only offer a preloaded ad at the upload boundary. A late response
        // stays cached for the next import and never interrupts study.
        if (requested && !showing) {
            val ready = ticket
            if (ready == null || owner == null || !active()) {
                SideEffect { done() }
            } else {
                DataCubeDialog(
                    onDismissRequest = {},
                    title = { Text("Upload saved") },
                    text = { Text("Watch an ad to continue.") },
                    confirmButton = {
                        Button(onClick = {
                            if (showing || ticket !== ready) return@Button
                            if (active()) {
                                showing = true
                                ticket = null
                                displayOnce(ready, history) { showing = false }
                            }
                            done()
                        }) { Text("Watch ad") }
                    }
                )
            }
        }
    }
}
