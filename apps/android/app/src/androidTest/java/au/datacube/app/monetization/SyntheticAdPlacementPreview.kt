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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Instrumentation-only fixture; no production configuration, SDK, account,
 * network, impression, reward, or clickable ad. Recompute on each state change. */
@Composable
internal fun SyntheticAdPlacementPreview(
    channel: DistributionAdChannel,
    placement: NativeAdPlacement,
    eligibility: NativeAdEligibility
) {
    val providerLabel = when (channel) {
        DistributionAdChannel.WEBSITE -> "Start.io fixture"
        DistributionAdChannel.OPPO -> "AdMob fixture"
        DistributionAdChannel.DEVELOPMENT -> null
    }
    if (providerLabel == null || !NativeAdPolicy.allows(placement, eligibility)) return
    // Ordinary content remains independent of this optional preview. No
    // retained ad object, effect, timer, request or callback survives removal.
    OutlinedCard(Modifier.fillMaxWidth().testTag("synthetic-ad-placement")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Simulated advertisement", style = MaterialTheme.typography.labelMedium)
            Text(providerLabel, style = MaterialTheme.typography.titleMedium)
            Text("Local test placeholder only. No ad network or reward.")
        }
    }
}
