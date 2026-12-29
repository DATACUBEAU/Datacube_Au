package au.datacube.app.monetization

import android.os.SystemClock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// Playback signals only control how long to wait. The server alone grants uses.
internal enum class RewardPlayback { FAILED, DISMISSED, COMPLETED }

internal fun interface RewardVideo {
    suspend fun show(intent: String): RewardPlayback
}

internal data class RewardReply(val state: String, val deadline: Instant? = null, val intent: String? = null)

internal class RewardPrompt(val message: String, val button: String? = null, val needsVideo: Boolean = false) {
    val choice = CompletableDeferred<Boolean>()
}

/** One foreground owner for all features. The screen's coroutine owns the pending
 * action, so leaving that screen cancels the dialog and releases the host. */
internal class RewardHost(
    val account: String,
    private val playbackTimeoutMs: Long = 3 * 60_000L
) {
    var eligible = false
    var busy by mutableStateOf(false)
        private set
    var showing by mutableStateOf(false)
        private set
    var prompt by mutableStateOf<RewardPrompt?>(null)
        private set
    var video by mutableStateOf<RewardVideo?>(null)
        private set
    private var loadedAt = 0L
    var retrying by mutableStateOf(false)
        private set
    var loadFailed by mutableStateOf(false)
        private set

    fun loading() { loadFailed = false }
    fun unavailable() { loadFailed = true }
    fun retry() {
        if (loadFailed && video == null && !showing && eligible) {
            loadFailed = false
            retrying = !retrying
        }
    }

    fun playable(now: Long) = eligible && !showing && lifetime(now) > 0L

    fun preload(ad: RewardVideo, now: Long) {
        loadFailed = false
        video = ad
        loadedAt = now
    }

    fun lifetime(now: Long): Long = if (video == null) 0L
        else (30 * 60_000L - (now - loadedAt)).coerceAtLeast(0L)

    fun discard() { video = null }

    private suspend fun ask(notice: RewardPrompt): Boolean {
        prompt = notice
        return try { notice.choice.await() } finally { prompt = null }
    }

    private suspend fun confirm(request: suspend (String) -> RewardReply, poll: Boolean): Boolean {
        // An unavailable or delayed callback must never cause an automatic second ad.
        val verified = withTimeoutOrNull(20_000L) {
            while (true) {
                val state = try { request("status").state }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { return@withTimeoutOrNull false }
                if (state == "active" || state == "exempt") break
                if (!poll || state != "watch") return@withTimeoutOrNull false
                delay(2_000L)
            }
            true
        }
        return verified == true
    }

    suspend fun authorize(
        feature: RewardFeature,
        request: suspend (String) -> RewardReply,
        canShow: () -> Boolean,
        now: () -> Long = { SystemClock.elapsedRealtime() }
    ): Boolean {
        if (busy) return false
        busy = true
        try {
            val initial = request("use")
            when (initial.state) {
                "allowed", "exempt" -> return true
                "watch" -> Unit
                else -> error("Unexpected balance response")
            }
            val end = initial.deadline?.atZone(ZoneId.systemDefault())?.format(DateTimeFormatter.ofPattern("HH:mm"))
            val label = feature.label
            val offer = if (end == null) "Watch an ad for 5 $label over the next 2 hours."
                else "Watch an ad for 5 more $label. Access still ends at $end."
            if (!ask(RewardPrompt(offer, "Watch ad", needsVideo = true))) return false
            val ad = checkNotNull(video)
            if (!canShow() || lifetime(now()) == 0L) {
                if (lifetime(now()) == 0L) discard()
                ask(RewardPrompt("Video expired or unavailable. Try again."))
                return false
            }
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
                    if (playback == RewardPlayback.FAILED) {
                        ask(RewardPrompt("Ad unavailable. No use spent."))
                        return false
                    }
                    // Dismissal may precede the earned callback. Do one immediate
                    // check and let the user decide whether to wait for a late receipt.
                    // After a timeout the user may still be in another activity.
                    // Require a deliberate recheck before attempting a debit.
                    var verified = playback != null &&
                        confirm(request, poll = playback == RewardPlayback.COMPLETED)
                    while (!verified) {
                        AdStage.RECEIPT_PENDING.record()
                        val retry = RewardPrompt(
                            "Reward unconfirmed. Check again without replaying.",
                            "Check again"
                        )
                        if (!ask(retry)) return false
                        verified = confirm(request, poll = false)
                    }
                    AdStage.RECEIPT_VERIFIED.record()
                }
                "active", "exempt" -> Unit // Another device or a membership change resolved it.
                else -> error("Offer unavailable")
            }
            currentCoroutineContext().ensureActive()
            // A dismissal or a status check alone never authorizes a feature.
            val debit = request("use")
            check(debit.state == "allowed" || debit.state == "exempt")
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ask(RewardPrompt("Couldn’t check access. Try again."))
            return false
        } finally {
            busy = false
        }
    }
}

internal val LocalRewardHost = staticCompositionLocalOf<RewardHost?> { null }

@Composable
internal fun rememberRewardHost(account: String, session: NativeAdSession?): RewardHost? {
    if (!DistributionAdChannel.current().verifiedRewards) return null
    val activity = LocalContext.current.hostActivity()
    val host = remember(account, activity, adPrivacyRevision) { RewardHost(account) }
    val active = session?.accountId == account && activity != null
    SideEffect { host.eligible = active }
    DisposableEffect(host) {
        onDispose {
            host.eligible = false
            host.discard()
        }
    }
    LaunchedEffect(host, session, host.showing, host.video, host.retrying) {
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
            host.loading()
            AdStage.VIDEO_LOAD.record()
            val loaded = try {
                if (activity.online()) withTimeoutOrNull(30_000L) { AdProvider.loadReward(activity) } else null
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { null }
            if (loaded == null) {
                AdStage.VIDEO_UNAVAILABLE.record()
                host.unavailable()
                delay(wait)
                wait = (wait * 2).coerceAtMost(300_000L)
            } else {
                AdStage.VIDEO_READY.record()
                host.preload(loaded, SystemClock.elapsedRealtime())
                return@LaunchedEffect
            }
        }
    }
    val notice = host.prompt
    if (notice != null) {
        val ready = !notice.needsVideo || (active && host.video != null && !host.showing &&
            host.lifetime(SystemClock.elapsedRealtime()) > 0)
        val retry = !ready && active && host.loadFailed
        AlertDialog(onDismissRequest = { notice.choice.complete(false) }, title = { Text("Study access") },
            text = { Text(when {
                ready -> notice.message
                !active -> "Video unavailable right now. Try again later."
                retry -> "No video available. No use spent."
                else -> "Loading video…"
            }) },
            confirmButton = {
                if (retry) TextButton(onClick = { host.retry() }) { Text("Retry") }
                else if (ready) Button(enabled = true, onClick = {
                    if (!notice.needsVideo || host.playable(SystemClock.elapsedRealtime())) notice.choice.complete(true)
                }) { Text(notice.button ?: "OK") }
            }, dismissButton = {
                if (notice.button != null) TextButton(onClick = { notice.choice.complete(false) }) { Text("Cancel") }
            })
    } else if (host.busy && !host.showing) {
        AlertDialog(onDismissRequest = {}, text = { Text("Checking access…") }, confirmButton = {})
    }
    return host
}

@Composable
internal fun rememberRewardAction(feature: RewardFeature): (() -> Unit) -> Unit {
    val host = LocalRewardHost.current ?: return { action -> action() }
    val activity = LocalContext.current.hostActivity()
    return key(host, feature) {
        val scope = rememberCoroutineScope()
        val launch: (() -> Unit) -> Unit = { action ->
            scope.launch {
                val allowed = host.authorize(feature, request = { verb ->
                    val reply = LocalMembershipClient.reward(host.account, feature.wire, verb)
                    RewardReply(reply.getString("state"),
                        if (reply.isNull("expiresAt")) null else Instant.parse(reply.getString("expiresAt")),
                        if (reply.isNull("intent")) null else reply.getString("intent"))
                }, canShow = { host.eligible && activity != null && activity.online() })
                ensureActive()
                if (allowed) action()
            }
        }
        launch
    }
}
