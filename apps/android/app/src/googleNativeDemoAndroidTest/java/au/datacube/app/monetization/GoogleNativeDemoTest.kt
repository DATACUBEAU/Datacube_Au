package au.datacube.app.monetization

import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.view.children
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.nativead.NativeAdView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class GoogleNativeDemoTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun onePublicDemoRequestRendersAndReleasesTheNativeView() {
        val activity = rule.activity
        assertEquals("au.datacube.app.admobdemo", activity.packageName)
        assertTrue(activity.applicationInfo.flags and ApplicationInfo.FLAG_TEST_ONLY != 0)
        assertTrue("Requires the Android emulator", Build.HARDWARE in setOf("ranchu", "goldfish"))

        val initialized = CountDownLatch(1)
        // The instrumentation thread performs SDK initialization off the UI thread.
        MobileAds.initialize(activity.applicationContext) { initialized.countDown() }
        assertTrue("AdMob initialization timed out", initialized.await(45, TimeUnit.SECONDS))
        Log.i("DataCubeDemo", "AdMob SDK ${MobileAds.getVersion()} initialized")

        val error = AtomicReference<String?>()
        val completed = CountDownLatch(1)
        val requests = AtomicInteger()
        val releases = AtomicInteger()
        val sdk = AdMobTestNativeAdapter(activity) { failure ->
            error.set("${failure.domain} code=${failure.code}")
        }
        val observed = object : NativeAdAdapter {
            override val provider = sdk.provider
            override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult {
                check(requests.incrementAndGet() == 1) { "Unexpected second native request" }
                val result = sdk.request(placement)
                completed.countDown()
                if (result !is NativeAdRequestResult.Loaded) return result
                return NativeAdRequestResult.Loaded(object : NativeAdCreative {
                    @Composable override fun Content() = result.creative.Content()
                    override fun close() {
                        result.creative.close()
                        releases.incrementAndGet()
                    }
                })
            }
        }
        val channel = DistributionAdChannel.OPPO
        val session = NativeAdSession("demo-account",
            NativeAdConfiguration(channel, channel.provider, AdServingMode.ISOLATED_TEST),
            NativeAdRouter(listOf(observed)), NativeAdEligibility(true, true, true, true, true, false, false))
        val visible = mutableStateOf(true)
        rule.setContent {
            if (visible.value) CompositionLocalProvider(LocalNativeAdSession provides session) {
                rememberNativeAd(NativeAdPlacement.HOME, session.accountId)?.let { creative ->
                    NativeAdCard(creative) { visible.value = false }
                }
            }
        }
        assertTrue("One public Google demo request timed out", completed.await(90, TimeUnit.SECONDS))
        error.get()?.let { throw AssertionError("One public Google demo request failed: $it") }
        rule.onNodeWithText("Advertisement").assertExists()
        val bound = rule.runOnIdle {
            val nativeView = checkNotNull(activity.window.decorView.nativeAdView())
            assertTrue(nativeView.isShown && nativeView.width > 0 && nativeView.height > 0)
            assertFalse((nativeView.headlineView as? TextView)?.text.isNullOrBlank())
            nativeView
        }
        rule.runOnIdle { visible.value = false }
        rule.onNodeWithText("Advertisement").assertDoesNotExist()
        rule.runOnIdle {
            assertFalse(bound.isAttachedToWindow)
            assertEquals(1, requests.get())
            assertEquals(1, releases.get())
        }
        Log.i("DataCubeDemo", "One Google demo native ad loaded, bound, detached and released")
    }

    private fun View.nativeAdView(): NativeAdView? = when (this) {
        is NativeAdView -> this
        is ViewGroup -> children.firstNotNullOfOrNull { it.nativeAdView() }
        else -> null
    }
}
