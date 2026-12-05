package au.datacube.app.monetization

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import au.datacube.app.ui.theme.DataCubeTheme
import org.junit.Rule
import org.junit.Test

class SyntheticAdPlacementPreviewTest {
    @get:Rule val rule = createComposeRule()
    private val eligible = NativeAdEligibility(true, true, true, true, true, false, false)

    @Test fun fixtureIsVisibleOnlyOnDesignatedChannelAndPlacement() {
        val channel = mutableStateOf(DistributionAdChannel.WEBSITE)
        val placement = mutableStateOf(NativeAdPlacement.HOME)
        rule.setContent {
            DataCubeTheme {
                Column {
                    Text("Core learning stays available")
                    SyntheticAdPlacementPreview(channel.value, placement.value, eligible)
                }
            }
        }
        val panel = rule.onNodeWithTag("synthetic-ad-placement")
        panel.assertExists()
        rule.onNodeWithText("Start.io fixture").assertExists()
        rule.onNodeWithText("Simulated advertisement").assertExists()
        rule.runOnIdle { channel.value = DistributionAdChannel.OPPO }
        rule.onNodeWithText("Start.io fixture").assertDoesNotExist()
        rule.onNodeWithText("AdMob fixture").assertExists()
        for (item in NativeAdPlacement.entries) {
            rule.runOnIdle { placement.value = item }
            if (item in setOf(NativeAdPlacement.HOME, NativeAdPlacement.DOCUMENT_OVERVIEW, NativeAdPlacement.SETTINGS)) {
                panel.assertExists()
            } else {
                panel.assertDoesNotExist()
            }
            rule.onNodeWithText("Core learning stays available").assertExists()
        }
        rule.runOnIdle {
            placement.value = NativeAdPlacement.HOME
            channel.value = DistributionAdChannel.DEVELOPMENT
        }
        panel.assertDoesNotExist()
        rule.onNodeWithText("Core learning stays available").assertExists()
    }

    @Test fun eligibilityChangesRemovePreviewWithoutBlockingLearning() {
        val state = mutableStateOf(eligible)
        rule.setContent {
            DataCubeTheme {
                Column {
                    Text("Core learning stays available")
                    SyntheticAdPlacementPreview(DistributionAdChannel.OPPO, NativeAdPlacement.HOME, state.value)
                }
            }
        }
        val panel = rule.onNodeWithTag("synthetic-ad-placement")
        for (denied in listOf(
            eligible.copy(providerReady = false),
            eligible.copy(consentAllowsAds = false),
            eligible.copy(ageEligible = false),
            eligible.copy(online = false),
            eligible.copy(foreground = false),
            eligible.copy(adFree = true),
            eligible.copy(busy = true)
        )) {
            rule.runOnIdle { state.value = eligible }
            panel.assertExists()
            rule.runOnIdle { state.value = denied }
            panel.assertDoesNotExist()
            rule.onNodeWithText("Core learning stays available").assertExists()
        }
    }
}
