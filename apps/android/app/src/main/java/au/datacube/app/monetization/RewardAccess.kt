package au.datacube.app.monetization

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import au.datacube.app.BuildConfig
import kotlinx.coroutines.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun interface RewardVideo {
    suspend fun show(intent: String): Boolean
}

internal enum class RewardFeature(val wire: String, val label: String) {
    IMAGE("image", "image attachments"),
    VOICE("voice", "voice notes"),
    PODCAST("podcast", "podcast generations")
}

internal class RewardHost(val account: String) {
    // One main-thread owner from the first balance check through dismissal or debit.
    private var owner: Any? = null
    fun claim(token: Any): Boolean {
        if (owner != null || showing) return false
        owner = token
        return true
    }
    fun release(token: Any) {
        if (owner === token) owner = null
    }

    var video by mutableStateOf<RewardVideo?>(null)
    var active by mutableStateOf(false)
    var showing by mutableStateOf(false)
}

internal val LocalRewardHost = staticCompositionLocalOf<RewardHost?> { null }

@Composable
internal fun rememberRewardHost(account: String, session: NativeAdSession?): RewardHost? {
    if (BuildConfig.DEBUG || BuildConfig.REWARDED_UNIT.isBlank() ||
        DistributionAdChannel.current() != DistributionAdChannel.OPPO) return null
    val activity = LocalContext.current.hostActivity()
    val host = remember(account, activity, adPrivacyRevision) { RewardHost(account) }
    DisposableEffect(host, session) {
        host.active = session?.accountId == account && activity != null
        onDispose {
            host.active = false
            host.video = null
        }
    }
    LaunchedEffect(host, session, host.showing) {
        if (activity == null || session?.accountId != account || host.showing) return@LaunchedEffect
        var wait = 30_000L
        while (isActive && host.active) {
            val loaded = try {
                if (activity.online()) withTimeoutOrNull(30_000L) { AdProvider.loadReward(activity) } else null
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { null }
            if (loaded == null) {
                delay(wait)
                wait = (wait * 2).coerceAtMost(300_000L)
            } else {
                host.video = loaded
                wait = 30_000L
                delay(30 * 60_000L)
                if (host.video === loaded) host.video = null
            }
        }
    }
    return host
}

/** Access is debited at operation start. A dismissal alone never grants a use. */
@Composable
internal fun rememberRewardAction(feature: RewardFeature): (() -> Unit) -> Unit {
    val host = LocalRewardHost.current ?: return { action -> action() }
    val activity = LocalContext.current.hostActivity()
    return key(host, feature) {
        val label = feature.label
        val token = remember { Any() }
        DisposableEffect(host, token) {
            onDispose { host.release(token) }
        }
        val scope = rememberCoroutineScope()
        var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
        var message by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var deadline by remember { mutableStateOf<Instant?>(null) }
        suspend fun request(action: String) = LocalMembershipClient.reward(host.account, feature.wire, action)
        fun runAction(watch: Boolean) {
            if (busy || pending == null) return
            busy = true
            message = null
            scope.launch {
                try {
                    if (watch) {
                        val ad = host.video ?: error("unavailable")
                        val ticket = request("intent")
                        when (ticket.getString("state")) {
                            "ready" -> {
                                val expiry = ticket.optString("expiresAt").takeIf { !ticket.isNull("expiresAt") }?.let { Instant.parse(it) }
                                check(expiry == deadline && host.active && activity != null &&
                                    activity.online() && host.video === ad && !host.showing)
                                host.showing = true
                                host.video = null
                                try {
                                    check(ad.show(ticket.getString("intent")))
                                } finally { host.showing = false }
                                // Wait for the signed server callback, never for a device credit.
                                withTimeoutOrNull(20_000L) {
                                    while (request("status").getString("state") !in listOf("active","exempt")) delay(2_000L)
                                    true
                                } ?: error("unconfirmed")
                            }
                            "active", "exempt" -> Unit
                            else -> error("retry")
                        }
                    }
                    val result = request("use")
                    when (result.getString("state")) {
                        "allowed", "exempt" -> {
                            val next = pending
                            pending = null
                            next?.invoke()
                        }
                        "watch" -> {
                            deadline = if (result.isNull("expiresAt")) null else Instant.parse(result.getString("expiresAt"))
                            val end = deadline?.atZone(ZoneId.systemDefault())?.format(DateTimeFormatter.ofPattern("HH:mm"))
                            message = if (end == null) "Watch an ad to unlock five $label for two hours."
                                else "Watch an ad for five more $label. Your access still ends at $end."
                        }
                        else -> error("retry")
                    }
                } catch (e: CancellationException) { throw e }
                  catch (_: Exception) {
                    pending = null
                    message = "Access could not be confirmed. Try again to check your balance."
                } finally {
                    busy = false
                    if (pending == null) host.release(token)
                }
            }
        }
        val notice = message
        if (notice != null) {
            fun cancel() { pending = null; message = null; host.release(token) }
            AlertDialog(onDismissRequest = { cancel() }, title = { Text("Study access") },
                text = { Text(if (pending != null && host.video == null) notice + " No ad is ready yet. You can cancel and try again." else notice) },
                confirmButton = {
                    if (pending == null) TextButton(onClick = { cancel() }) { Text("OK") }
                    else Button(enabled = host.active && host.video != null && !host.showing,
                        onClick = { runAction(true) }) { Text("Watch ad") }
                }, dismissButton = {
                    if (pending != null) TextButton(onClick = { cancel() }) { Text("Cancel") }
                })
        } else if (busy && !host.showing) {
            AlertDialog(onDismissRequest = {}, text = { Text("Checking access…") }, confirmButton = {})
        }
        val launch: (() -> Unit) -> Unit = { action ->
            if (pending == null && !busy && host.claim(token)) {
                pending = action
                runAction(false)
            }
        }
        launch
    }
}
