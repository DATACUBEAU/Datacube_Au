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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException

private data class Balance(val name: String, val left: Int, val limit: Int, val end: Instant?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RewardUsageSheet(account: String, openWebsite: () -> Unit, close: () -> Unit) {
    val supported = LocalRewardHost.current?.account == account
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf<String?>(null) }
    var rows by remember { mutableStateOf(emptyList<Balance>()) }
    LaunchedEffect(account, refresh) {
        loading = true
        info = null
        rows = emptyList()
        try {
            val result = LocalMembershipClient.rewardSummary(account)
            when (result.getString("state")) {
                "exempt" -> info = "Your membership includes these features without ads."
                "unavailable" -> info = "Reward balances are currently unavailable."
                "summary" -> {
                    val balances = result.getJSONArray("balances")
                    val entries = List(balances.length()) { balances.getJSONObject(it) }
                    rows = listOf(RewardFeature.IMAGE to "Photos & camera", RewardFeature.VOICE to "Voice notes",
                        RewardFeature.PODCAST to "Podcast generation").map { (feature, title) ->
                        val entry = entries.single { it.getString("feature") == feature.wire }
                        Balance(title, entry.getInt("remaining"), entry.getInt("limit"),
                            if (entry.isNull("expiresAt")) null else Instant.parse(entry.getString("expiresAt")))
                    }
                }
                else -> error("Unexpected account status")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            info = "Couldn’t load balances. Check your connection and refresh."
        } finally { loading = false }
    }
    // Recheck when the first active window ends, only while the sheet is open.
    LaunchedEffect(rows) {
        val now = System.currentTimeMillis()
        val end = rows.mapNotNull { it.end?.toEpochMilli() }.filter { it > now }.minOrNull()
        if (end != null) {
            kotlinx.coroutines.delay(end - now + 500L)
            refresh++
        }
    }
    ModalBottomSheet(onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Rewards & usage", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(enabled = !loading, onClick = { refresh++ }) { Text("Refresh") }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            info?.let { Text(it) }
            if (rows.isNotEmpty()) {
                Text(if (supported) "Choose a feature to watch an ad and unlock five uses for two hours. At zero, you can refill without changing the end time."
                    else "These are your account balances. This edition doesn’t require rewarded ads.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())
                rows.forEach { row ->
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(row.name, fontWeight = FontWeight.SemiBold)
                            val detail = when {
                                row.end == null -> "No active reward"
                                row.left == 0 -> "Refill window ends at ${clock.format(row.end)}"
                                else -> "Expires at ${clock.format(row.end)}"
                            }
                            Text(detail, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${row.left} / ${row.limit} left", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            OutlinedButton(onClick = { close(); openWebsite() }, modifier = Modifier.fillMaxWidth()) {
                Text("View usage on website")
            }
        }
    }
}
