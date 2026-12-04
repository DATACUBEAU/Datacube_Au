package au.datacube.app.monetization

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale
import au.datacube.app.monetization.SyntheticOfflineRewardLedger.Snapshot
import au.datacube.app.monetization.SyntheticOfflineRewardLedger.WindowStatus

internal data class FixtureBalanceText(val count: String, val description: String)

/** The panel is display-only and lives in the instrumentation APK, never the
 * application navigation or production entitlement path. The harness supplies
 * simulated server time and a single transactional snapshot. */
internal fun fixtureBalanceText(snapshot: Snapshot?, serverNow: Long?): FixtureBalanceText {
    val unavailable = FixtureBalanceText("0 / 5", "Balance unavailable")
    if (serverNow == null || serverNow !in 1L..9_007_199_254_740_991L || snapshot == null)
        return unavailable
    if (snapshot.status == WindowStatus.UNAVAILABLE) return unavailable
    if (snapshot.status == WindowStatus.ABSENT) return FixtureBalanceText("0 / 5", "No active test window")
    val issued = snapshot.issuedAt ?: return unavailable
    val expires = snapshot.expiresAt ?: return unavailable
    if (issued <= 0L || expires !in issued..9_007_199_254_740_991L ||
        expires - issued != 7_200_000L || serverNow < issued || snapshot.remaining !in 0..5)
        return unavailable
    if (serverNow >= expires) return FixtureBalanceText("0 / 5", "Test window expired")
    if (snapshot.status != WindowStatus.ACTIVE) return unavailable
    // Round up only for display. Exact expiry is always enforced above.
    val seconds = (expires - serverNow + 999L) / 1000L
    val time = String.format(Locale.ROOT,"%02d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60)
    val state = if (snapshot.remaining == 0) "Test allowance used" else "Test window active"
    return FixtureBalanceText("${snapshot.remaining} / 5", "$state · $time remaining")
}

@Composable
internal fun SyntheticRewardPanel(snapshots: Map<RewardFeature, Snapshot>, serverNow: Long?) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Synthetic reward test", style = MaterialTheme.typography.titleLarge)
        Text("Simulated balances only. No ads, purchases or learning restrictions.")
        for (feature in listOf(RewardFeature.IMAGE,RewardFeature.VOICE,RewardFeature.PODCAST)) {
            val label = when (feature) {
                RewardFeature.IMAGE -> "Image operations"
                RewardFeature.VOICE -> "Voice-note sends"
                RewardFeature.PODCAST -> "Podcast generations"
            }
            val balance = fixtureBalanceText(snapshots[feature],serverNow)
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(label, style = MaterialTheme.typography.titleMedium)
                    Text("$label: ${balance.count}")
                    Text(balance.description, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
