package au.datacube.app.monetization

import android.app.Activity
import com.startapp.sdk.adsbase.Ad
import com.startapp.sdk.adsbase.StartAppAd
import com.startapp.sdk.adsbase.StartAppSDK
import com.startapp.sdk.adsbase.adlisteners.AdDisplayListener
import com.startapp.sdk.adsbase.adlisteners.AdEventListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A client observation. Only the server-issued signed lease can authorize the operation. */
internal enum class TestVideoResult { UNAVAILABLE, DISMISSED, AWAITING_VERIFICATION }

internal class TestRewardVideoEvents {
    val result = CompletableDeferred<TestVideoResult>()
    private var displayed = false
    private var completed = false

    @Synchronized fun displayed() { displayed = true }
    @Synchronized fun completed() { if (displayed) completed = true }
    @Synchronized fun hidden() {
        result.complete(if (completed) TestVideoResult.AWAITING_VERIFICATION else TestVideoResult.DISMISSED)
    }
    fun failed() { result.complete(TestVideoResult.UNAVAILABLE) }
}

/** The isolated host supplies authorized test initialization and cancels this call on loss of eligibility. */
internal suspend fun presentStartIoTestReward(
    activity: Activity,
    channel: DistributionAdChannel,
    accepted: Boolean,
    eligible: () -> Boolean
): TestVideoResult = withContext(Dispatchers.Main.immediate) {
    fun canShow() = accepted && channel == DistributionAdChannel.WEBSITE &&
        !activity.isFinishing && !activity.isDestroyed && eligible()
    if (!canShow()) return@withContext TestVideoResult.UNAVAILABLE

    StartAppSDK.setTestAdsEnabled(true)
    val ad = StartAppAd(activity)
    val loaded = CompletableDeferred<Boolean>()
    val events = TestRewardVideoEvents()
    var showing = false
    try {
        ad.loadAd(StartAppAd.AdMode.REWARDED_VIDEO, object : AdEventListener {
            override fun onReceiveAd(ad: Ad) { loaded.complete(true) }
            override fun onFailedToReceiveAd(ad: Ad?) { loaded.complete(false) }
        })
        // Only loading is bounded. The SDK controls video duration and completion.
        if (withTimeoutOrNull(30_000) { loaded.await() } != true || !canShow()) {
            return@withContext TestVideoResult.UNAVAILABLE
        }
        ad.setVideoListener { events.completed() }
        showing = ad.showAd(object : AdDisplayListener {
            override fun adDisplayed(ad: Ad) = events.displayed()
            override fun adHidden(ad: Ad) = events.hidden()
            override fun adNotDisplayed(ad: Ad) = events.failed()
            override fun adClicked(ad: Ad) {}
        })
        if (!showing) return@withContext TestVideoResult.UNAVAILABLE
        events.result.await()
    } finally {
        loaded.cancel()
        ad.setVideoListener(null)
        if (showing && !events.result.isCompleted) ad.close()
        events.result.cancel()
    }
}
