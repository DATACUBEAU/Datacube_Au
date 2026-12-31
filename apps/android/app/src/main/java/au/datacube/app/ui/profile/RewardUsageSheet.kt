package au.datacube.app.ui.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import au.datacube.app.monetization.LocalMembershipClient
import au.datacube.app.monetization.LocalRewardHost
import au.datacube.app.monetization.RewardFeature
import au.datacube.app.monetization.hostActivity
import au.datacube.app.monetization.requestReward
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import java.time.Instant
import android.os.SystemClock
import kotlinx.coroutines.CancellationException

private data class Balance(val feature: RewardFeature, val name: String, val left: Int, val limit: Int, val end: Instant?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RewardUsageSheet(account: String, openWebsite: () -> Unit, close: () -> Unit) {
    val host = LocalRewardHost.current ?: return
    if (host.account != account) return
    val device = host.device
    val activity = LocalContext.current.hostActivity()
    val scope = rememberCoroutineScope()
    var selected by remember(host) { mutableStateOf<RewardFeature?>(null) }
    var retry by remember(host) { mutableStateOf<RewardFeature?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf<String?>(null) }
    var rows by remember { mutableStateOf(emptyList<Balance>()) }
    var offset by remember { mutableStateOf(0L) }
    var now by remember { mutableStateOf(0L) }
    LaunchedEffect(account, refresh, device) {
        loading = true
        info = null
        rows = emptyList()
        try {
            val features = listOf(RewardFeature.IMAGE to "Photos & camera", RewardFeature.VOICE to "Voice notes",
                RewardFeature.PODCAST to "Podcast generation")
            if (device != null) {
                now = System.currentTimeMillis()
                offset = now - SystemClock.elapsedRealtime()
                rows = features.map { (feature, title) ->
                    val b = device.balance(feature)
                    Balance(feature, title, b.left, 5, b.end)
                }
                return@LaunchedEffect
            }
            val result = LocalMembershipClient.rewardSummary(account)
            when (result.getString("state")) {
                "exempt" -> info = "Included in your plan."
                "unavailable" -> info = "Balances unavailable."
                "summary" -> {
                    now = result.optLong("serverNow", System.currentTimeMillis())
                    offset = now - SystemClock.elapsedRealtime()
                    val balances = result.getJSONArray("balances")
                    val entries = List(balances.length()) { balances.getJSONObject(it) }
                    rows = features.map { (feature, title) ->
                        val entry = entries.single { it.getString("feature") == feature.wire }
                        Balance(feature, title, entry.getInt("remaining"), entry.getInt("limit"),
                            if (entry.isNull("expiresAt")) null else Instant.parse(entry.getString("expiresAt")))
                    }
                }
                else -> error("Unexpected account status")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            info = "Couldn’t load balances. Try again."
        } finally { loading = false }
    }
    // One clock for the entire sheet. Stop on dismissal or after the last expiry.
    LaunchedEffect(rows, offset) {
        val last = rows.mapNotNull { it.end?.toEpochMilli() }.maxOrNull() ?: return@LaunchedEffect
        while (now < last) {
            kotlinx.coroutines.delay(minOf(1000L, last - now))
            now = offset + SystemClock.elapsedRealtime()
        }
    }
    ModalBottomSheet(onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Rewards & usage", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(enabled = !loading && !host.busy, onClick = { refresh++ }) { Text("Refresh") }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            info?.let { Text(it) }
            if (rows.isNotEmpty()) {
                Text("Watch an ad to unlock 5 uses of one feature for 2 hours. At zero, refill for the time left.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!host.eligible && !host.busy) {
                    Text("Video unavailable right now.", style = MaterialTheme.typography.bodySmall)
                }
                rows.forEach { row ->
                    val seconds = ((row.end?.toEpochMilli() ?: 0L) - now).coerceAtLeast(0L).let { (it + 999) / 1000 }
                    val left = if (seconds > 0) row.left else 0
                    val tint = if (left > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(row.name, fontWeight = FontWeight.SemiBold,
                                color = if (left > 0) MaterialTheme.colorScheme.onSurface else tint)
                            Text(rewardTime(seconds, left), style = MaterialTheme.typography.bodySmall, color = tint)
                        }
                        Text("$left / ${row.limit} left", style = MaterialTheme.typography.labelLarge, color = tint)
                    }
                    if (left == 0) {
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = host.eligible && !host.busy && selected == null && !loading,
                            onClick = {
                                if (selected == null && !host.busy) {
                                    selected = row.feature
                                    scope.launch {
                                        try {
                                            val filled = host.requestReward(row.feature, activity, refillOnly = true)
                                            retry = if (filled) null else row.feature
                                            refresh++
                                        } finally {
                                            selected = null
                                        }
                                    }
                                }
                            }
                        ) {
                            Text(when (row.feature) {
                                selected -> if (host.showing) "Playing…" else "Checking…"
                                retry -> "Try again · Watch ad"
                                else -> "Watch ad · +5 uses"
                            })
                        }
                    }
                }
            }
            if (device == null) OutlinedButton(onClick = { close(); openWebsite() }, modifier = Modifier.fillMaxWidth()) {
                Text("View web usage")
            }
        }
    }
}

internal fun rewardTime(seconds: Long, left: Int): String {
    if (seconds <= 0) return "Inactive"
    val time = listOfNotNull((seconds / 3600).takeIf { it > 0 }, seconds / 60 % 60, seconds % 60)
        .joinToString(":") { it.toString().padStart(2, '0') }
    return if (left > 0) "$time left" else "Empty · $time left"
}
