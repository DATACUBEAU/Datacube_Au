package au.datacube.app.monetization

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import au.datacube.app.monetization.SyntheticOfflineRewardLedger.Snapshot
import au.datacube.app.monetization.SyntheticOfflineRewardLedger.WindowStatus
import au.datacube.app.ui.theme.DataCubeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SyntheticRewardPanelTest {
    @get:Rule val rule = createComposeRule()
    private val start = 1000L
    private val expiry = start + 7_200_000L
    private fun active(remaining: Int) = Snapshot(remaining,start,expiry,WindowStatus.ACTIVE)

    @Test fun independentBalancesExpireAtOriginalDeadlineWithoutAutomaticReset() {
        val clock = mutableStateOf<Long?>(start)
        val rows = mutableStateOf(mapOf(
            RewardFeature.IMAGE to active(4),
            RewardFeature.VOICE to active(5),
            RewardFeature.PODCAST to active(0)
        ))
        rule.setContent { DataCubeTheme { SyntheticRewardPanel(rows.value,clock.value) } }
        rule.onNodeWithText("Image operations: 4 / 5").assertExists()
        rule.onNodeWithText("Voice-note sends: 5 / 5").assertExists()
        rule.onNodeWithText("Podcast generations: 0 / 5").assertExists()
        rule.onNodeWithText("Test allowance used · 02:00:00 remaining").assertExists()
        rule.runOnIdle { clock.value = expiry-1 }
        rule.onNodeWithText("Test allowance used · 00:00:01 remaining").assertExists()
        rule.runOnIdle { clock.value = expiry }
        rule.onNodeWithText("Image operations: 0 / 5").assertExists()
        rule.onNodeWithText("Voice-note sends: 0 / 5").assertExists()
        rule.runOnIdle { clock.value = expiry+1 }
        rule.onNodeWithText("Image operations: 0 / 5").assertExists()
        rule.runOnIdle { clock.value = null }
        rule.onNodeWithText("Image operations: 0 / 5").assertExists()
    }

    @Test fun invalidClockAndMalformedWindowsFailClosed() {
        val unavailable = FixtureBalanceText("0 / 5","Balance unavailable")
        assertEquals(unavailable,fixtureBalanceText(active(6),start))
        assertEquals(unavailable,fixtureBalanceText(active(5).copy(expiresAt=expiry+1),start))
        assertEquals(unavailable,fixtureBalanceText(active(5),start-1))
        assertEquals(unavailable,fixtureBalanceText(active(5),null))
        assertEquals(unavailable,fixtureBalanceText(active(5).copy(status=WindowStatus.UNAVAILABLE),start))
        assertEquals(FixtureBalanceText("0 / 5","No active test window"),
            fixtureBalanceText(Snapshot(0,null,null,WindowStatus.ABSENT),start))
        assertEquals(FixtureBalanceText("0 / 5","Test window expired"),fixtureBalanceText(active(5),expiry))
    }
}
