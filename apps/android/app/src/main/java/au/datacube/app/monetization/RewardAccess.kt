package au.datacube.app.monetization

import android.os.SystemClock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// OPPO requires a server receipt. Website grants are confined to DeviceRewards.
internal enum class RewardPlayback { FAILED, DISMISSED, COMPLETED }

internal fun interface RewardVideo {
    suspend fun show(intent: String): RewardPlayback
}

internal data class RewardReply(val state: String, val deadline: Instant? = null, val intent: String? = null)

internal class RewardPrompt(val message: String) {
    val choice = CompletableDeferred<Boolean>()
}

/** One foreground owner for all features. The screen's coroutine owns the pending
 * action, so leaving that screen cancels the dialog and releases the host. */
internal class RewardHost(
    val account: String,
    private val playbackTimeoutMs: Long = 3 * 60_000L,
    val device: DeviceRewards? = null,
    private val notify: (String) -> Unit = {}
) {
    var eligible by mutableStateOf(false)
    var checkingPlan = false
    var busy by mutableStateOf(false)
        private set
    var showing by mutableStateOf(false)
        private set
    var prompt by mutableStateOf<RewardPrompt?>(null)
        private set
    var video by mutableStateOf<RewardVideo?>(null)
        private set
    private var loadedAt = 0L
    // A delayed receipt can arrive after the short foreground check.
    // A subsequent action always checks its balance before offering another video.
    private val pendingUntil = mutableMapOf<RewardFeature, Long>()

    fun playable(now: Long) = eligible && !showing && lifetime(now) > 0L

    fun preload(ad: RewardVideo, now: Long) {
        video = ad
        loadedAt = now
    }

    fun lifetime(now: Long): Long = if (video == null) 0L
        else (30 * 60_000L - (now - loadedAt)).coerceAtLeast(0L)

    fun discard() { video = null }

    // All callers run on the main thread. Join a preload or retry during backoff.
    private var loading: CompletableDeferred<RewardVideo?>? = null
    suspend fun obtain(now: () -> Long, load: suspend () -> RewardVideo?): RewardVideo? {
        if (!eligible || showing) return null
        if (playable(now())) return video
        loading?.let { return it.await() }
        val attempt = CompletableDeferred<RewardVideo?>()
        loading = attempt
        try {
            AdStage.VIDEO_LOAD.record()
            val ad = try {
                var returned = false
                val result = withTimeoutOrNull(30_000L) { load().also { returned = true } }
                if (!returned) AdStage.VIDEO_LOAD_TIMEOUT.record()
                result
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (_: Exception) { AdStage.REQUEST_EXCEPTION.record(); null }
            currentCoroutineContext().ensureActive()
            if (ad == null || !eligible || showing) {
                AdStage.VIDEO_UNAVAILABLE.record()
                return null
            }
            preload(ad, now())
            AdStage.VIDEO_READY.record()
            attempt.complete(ad)
            return ad
        } finally {
            attempt.complete(null)
            loading = null
        }
    }

    private suspend fun ask(notice: RewardPrompt): Boolean {
        prompt = notice
        return try { notice.choice.await() } finally { prompt = null }
    }

    private suspend fun credited(request: suspend (String) -> RewardReply): Boolean {
        repeat(4) { attempt ->
            if (attempt > 0) delay(1_000L)
            val state = try { request("status").state }
                catch (_: java.io.IOException) { "watch" }
            if (state == "active" || state == "exempt") return true
            if (state != "watch") return false
        }
        return false
    }

    suspend fun authorize(
        feature: RewardFeature,
        request: suspend (String) -> RewardReply,
        canShow: () -> Boolean,
        now: () -> Long = { SystemClock.elapsedRealtime() },
        refillOnly: Boolean = false,
        load: (suspend () -> RewardVideo?)? = null
    ): Boolean {
        if (busy) return false
        val backend = request
        val request: suspend (String) -> RewardReply = { verb ->
            device?.request(feature, verb) ?: backend(verb)
        }
        busy = true
        try {
            val initial = request(if (refillOnly) "status" else "use")
            when (initial.state) {
                "allowed", "exempt" -> {
                    pendingUntil.remove(feature)
                    return true
                }
                "active" -> return refillOnly
                "watch" -> Unit
                else -> error("Unexpected balance response")
            }
            if ((pendingUntil[feature] ?: 0L) > now()) {
                notify("Your reward is processing.")
                return false
            }
            val ad = if (load != null && canShow()) obtain(now, load) else video
            if (ad == null || !canShow() || lifetime(now()) == 0L) {
                notify("No video available right now.")
                return false
            }
            val end = initial.deadline?.atZone(ZoneId.systemDefault())?.format(DateTimeFormatter.ofPattern("HH:mm"))
            val duration = if (end == null) "for 2 hours" else "until $end"
            if (!refillOnly && !ask(RewardPrompt("Watch an ad for 5 ${feature.label} $duration?"))) return false
            if (!canShow() || video !== ad || lifetime(now()) == 0L) return false
            val ticket = request("intent")
            when (ticket.state) {
                "ready" -> {
                    // Recheck the offer, foreground session and creative after the network round trip.
                    check(ticket.deadline == initial.deadline && canShow() && video === ad && lifetime(now()) > 0)
                    val id = checkNotNull(ticket.intent)
                    showing = true
                    discard()
                    AdStage.VIDEO_OPEN.record()
                    // An SDK can lose its dismissal callback. Stop waiting without
                    // closing the provider UI, replaying, or inferring completion.
                    val playback = try {
                        withTimeoutOrNull(playbackTimeoutMs) { ad.show(id) }
                    } finally {
                        showing = false
                    }
                    when (playback) {
                        null -> AdStage.VIDEO_TIMEOUT
                        RewardPlayback.FAILED -> AdStage.VIDEO_FAILED
                        RewardPlayback.DISMISSED -> AdStage.VIDEO_DISMISSED
                        RewardPlayback.COMPLETED -> AdStage.VIDEO_COMPLETED
                    }.record()
                    // Late credits remain on the server for the next action. Never
                    // launch a feature after a skip, timeout or navigation away.
                    if (playback != RewardPlayback.COMPLETED) {
                        if (playback == RewardPlayback.FAILED) notify("Video unavailable.")
                        return false
                    }
                    if (device != null) {
                        device.credit(feature)
                        currentCoroutineContext().ensureActive()
                        return refillOnly || request("use").state == "allowed"
                    }
                    pendingUntil[feature] = now() + 60_000L
                    if (withTimeoutOrNull(6_000L) { credited(request) } != true) {
                        AdStage.RECEIPT_PENDING.record()
                        notify("Your reward is processing.")
                        return false
                    }
                    pendingUntil.remove(feature)
                    AdStage.RECEIPT_VERIFIED.record()
                }
                "active", "exempt" -> Unit // Another device or a membership change resolved it.
                else -> error("Offer unavailable")
            }
            currentCoroutineContext().ensureActive()
            if (refillOnly) return true
            // A dismissal or a status check alone never authorizes a feature.
            val debit = request("use")
            check(debit.state == "allowed" || debit.state == "exempt")
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notify("Access unavailable right now.")
            return false
        } finally {
            busy = false
        }
    }
}

internal val LocalRewardHost = staticCompositionLocalOf<RewardHost?> { null }

@Composable
internal fun rememberRewardHost(account: String, session: NativeAdSession?, planExempt: Boolean): RewardHost? {
    val channel = DistributionAdChannel.current()
    val local = channel == DistributionAdChannel.WEBSITE && !au.datacube.app.BuildConfig.DEBUG &&
        au.datacube.app.BuildConfig.NATIVE_APP_ID.isNotBlank()
    if (!local && !channel.verifiedRewards) return null
    val activity = LocalContext.current.hostActivity()
    val context = LocalContext.current.applicationContext
    val host = remember(account, activity, adPrivacyRevision) {
        RewardHost(account, device = if (local) DeviceRewards.open(context, account) else null) { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val active = session?.accountId == account && activity != null
    SideEffect {
        host.eligible = active
        host.checkingPlan = !planExempt && !active
    }
    DisposableEffect(host) {
        onDispose {
            host.eligible = false
            host.discard()
        }
    }
    LaunchedEffect(host, session, host.showing, host.video) {
        if (activity == null || !active || host.showing) return@LaunchedEffect
        // A photo picker pauses AU. Reuse a fresh video only after eligibility returns.
        val cached = host.video
        if (cached != null) {
            delay(host.lifetime(SystemClock.elapsedRealtime()))
            if (host.video === cached) host.discard()
            return@LaunchedEffect
        }
        var wait = 30_000L
        while (isActive) {
            val loaded = host.obtain(SystemClock::elapsedRealtime) {
                if (activity.online()) AdProvider.loadReward(activity) else null
            }
            if (loaded == null) {
                delay(wait)
                wait = (wait * 2).coerceAtMost(300_000L)
            } else {
                return@LaunchedEffect
            }
        }
    }
    host.prompt?.let { offer ->
        if (!active || host.video == null) {
            SideEffect { offer.choice.complete(false) }
        } else {
            AlertDialog(
                onDismissRequest = { offer.choice.complete(false) },
                text = { Text(offer.message) },
                confirmButton = {
                    Button(enabled = true, onClick = {
                        offer.choice.complete(host.playable(SystemClock.elapsedRealtime()))
                    }) { Text("Watch ad") }
                },
                dismissButton = {
                    TextButton(onClick = { offer.choice.complete(false) }) { Text("Cancel") }
                }
            )
        }
    }
    // Retain the host across the pause caused by the SDK fullscreen activity.
    return host
}

@Composable
internal fun rememberRewardAction(feature: RewardFeature): (() -> Unit) -> Unit {
    val request = rememberRewardDelivery(feature)
    return { action -> request { action() } }
}

internal typealias RewardDelivery = (onFailure: (() -> Unit)?) -> Unit

@Composable
internal fun rememberRewardDelivery(feature: RewardFeature): (RewardDelivery) -> Unit {
    val host = LocalRewardHost.current ?: return { action -> action(null) }
    val activity = LocalContext.current.hostActivity()
    return key(host, feature) {
        val scope = rememberCoroutineScope()
        val launch: (RewardDelivery) -> Unit = { action ->
            scope.launch {
                if (host.device != null && !host.eligible) {
                    // A photo picker pauses the activity. Give the returning session a
                    // chance to reattach, without showing an ad to an unverified account.
                    if (host.checkingPlan && activity != null && activity.online()) {
                        withTimeoutOrNull(5000L) {
                            while (!host.eligible && host.checkingPlan) delay(100)
                        }
                    }
                    if (!host.eligible) {
                        ensureActive()
                        action(null)
                        return@launch
                    }
                }
                val allowed = host.requestReward(feature, activity)
                ensureActive()
                if (allowed) action(host.device?.refundOnFailure(feature))
            }
        }
        launch
    }
}

// A Settings refill is already an explicit opt-in. It never launches or debits a feature.
internal suspend fun RewardHost.requestReward(
    feature: RewardFeature, activity: android.app.Activity?, refillOnly: Boolean = false
): Boolean {
    fun canShow() = eligible && activity != null && !activity.isFinishing &&
        !activity.isDestroyed && activity.online()
    if (refillOnly && !canShow()) return false
    return authorize(feature, request = { verb ->
        val reply = LocalMembershipClient.reward(account, feature.wire, verb)
        RewardReply(reply.getString("state"),
            if (reply.isNull("expiresAt")) null else Instant.parse(reply.getString("expiresAt")),
            if (reply.isNull("intent")) null else reply.getString("intent"))
    }, canShow = ::canShow, refillOnly = refillOnly, load = {
        if (activity != null && canShow()) AdProvider.loadReward(activity) else null
    })
}
