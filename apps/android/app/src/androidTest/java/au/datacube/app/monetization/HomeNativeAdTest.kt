package au.datacube.app.monetization

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import au.datacube.app.ui.home.HomeScreen
import au.datacube.app.ui.theme.DataCubeTheme
import io.github.jan.supabase.auth.user.UserInfo
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HomeNativeAdTest {
    @get:Rule val rule = createComposeRule()
    private val channel = DistributionAdChannel.WEBSITE
    private val config = NativeAdConfiguration(channel, channel.provider, AdServingMode.ISOLATED_TEST)
    private val eligible = NativeAdEligibility(true, true, true, true, true, false, false)
    private val account = UserInfo(aud = "authenticated", id = "00000000-0000-4000-8000-000000000001")

    private inner class Fixture : NativeAdAdapter {
        override val provider = "startio"
        val loaded = CompletableDeferred<Unit>()
        var requests = 0
        var releases = 0

        override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult {
            requests++
            loaded.await()
            return NativeAdRequestResult.Loaded(object : NativeAdCreative {
                @Composable override fun Content() = SyntheticAdPlacementPreview(channel, placement, eligible)
                override fun close() { releases++ }
            })
        }
    }

    @Composable
    private fun Screen(session: NativeAdSession?) {
        CompositionLocalProvider(LocalNativeAdSession provides session) {
            DataCubeTheme {
                HomeScreen(user = account, recentDocuments = emptyList(), onImportDocument = {},
                    onNavigateToDocuments = {}, onNavigateToGist = {}, onNavigateToChat = {},
                    onOpenDocument = {}, onNavigateSettings = {})
            }
        }
    }

    @Test fun delayedProviderLoadRendersOnceAndDismissalReleasesTheCreative() {
        val adapter = Fixture()
        val session = NativeAdSession(account.id, config, NativeAdRouter(listOf(adapter)), eligible)
        val current = mutableStateOf(session.copy(configuration = NativeAdConfiguration.forChannel(channel)))
        rule.setContent { Screen(current.value) }
        rule.onNodeWithText("Advertisement").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(0, adapter.requests)
            current.value = session
        }
        rule.runOnIdle { assertEquals(1, adapter.requests) }
        rule.onNodeWithText("Advertisement").assertDoesNotExist()
        rule.runOnIdle { adapter.loaded.complete(Unit) }
        rule.onNodeWithText("Start.io fixture").assertExists()
        rule.onNodeWithContentDescription("Dismiss advertisement").performClick()
        rule.onNodeWithText("Advertisement").assertDoesNotExist()
        rule.onNodeWithText("DataCube AU").assertExists()
        rule.runOnIdle {
            assertEquals(1, adapter.requests)
            assertEquals(1, adapter.releases)
        }
    }

    @Test fun replacingSessionDropsLateResultAndRecoversOnReconnect() {
        val disconnected = Fixture()
        val online = Fixture()
        val session = NativeAdSession(account.id, config, NativeAdRouter(listOf(disconnected)), eligible)
        val current = mutableStateOf<NativeAdSession?>(session)
        rule.setContent { Screen(current.value) }
        rule.runOnIdle {
            assertEquals(1, disconnected.requests)
            current.value = null
        }
        rule.waitForIdle()
        rule.runOnIdle {
            disconnected.loaded.complete(Unit)
            current.value = session.copy(router = NativeAdRouter(listOf(online)))
        }
        rule.onNodeWithText("Advertisement").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(1, online.requests)
            online.loaded.complete(Unit)
        }
        rule.onNodeWithText("Advertisement").assertExists()
        rule.runOnIdle { current.value = null }
        rule.onNodeWithText("Advertisement").assertDoesNotExist()
        rule.runOnIdle { assertEquals(1, online.releases) }
    }

    @Test fun withdrawingEligibilityOrChangingAccountReleasesWithoutAnotherRequest() {
        val adapter = Fixture()
        adapter.loaded.complete(Unit)
        val session = NativeAdSession(account.id, config, NativeAdRouter(listOf(adapter)), eligible)
        val current = mutableStateOf(session)
        rule.setContent { Screen(current.value) }
        rule.onNodeWithText("Advertisement").assertExists()
        rule.runOnIdle { current.value = session.copy(eligibility = eligible.copy(busy = true)) }
        rule.onNodeWithText("Advertisement").assertDoesNotExist()
        rule.runOnIdle { current.value = session.copy(accountId = "different-test-account") }
        rule.onNodeWithText("Advertisement").assertDoesNotExist()
        rule.onNodeWithText("DataCube AU").assertExists()
        rule.runOnIdle {
            assertEquals(1, adapter.requests)
            assertEquals(1, adapter.releases)
        }
    }
}
