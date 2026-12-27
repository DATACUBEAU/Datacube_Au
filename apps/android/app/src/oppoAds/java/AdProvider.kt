package au.datacube.app.monetization

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAdView
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine

import au.datacube.app.BuildConfig
import android.app.Activity
import com.google.android.ump.UserMessagingPlatform
import com.google.android.ump.ConsentRequestParameters
import com.google.android.gms.ads.MobileAds
import kotlinx.coroutines.CompletableDeferred

internal object AdProvider {
    private val readiness = AdReadiness()
    suspend fun prepare(activity: Activity): NativeAdAdapter? {
        val info = UserMessagingPlatform.getConsentInformation(activity)
        val ready = CompletableDeferred<Boolean>()
        var updateFailed = false
        info.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
            if (activity.isDestroyed || activity.isFinishing || !ready.isActive) ready.complete(false)
            else UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { error ->
                if (error != null) AdStage.PRIVACY_UPDATE_ERROR.record()
                ready.complete(info.canRequestAds())
            }
        }, {
            updateFailed = true
            AdStage.PRIVACY_UPDATE_ERROR.record()
            ready.complete(info.canRequestAds())
        })
        val allowed = try { ready.await() } finally { ready.cancel() }
        // A transient update failure before a form opens is retryable. A
        // completed form with no permission must never trigger a prompt loop.
        if (updateFailed && !allowed) throw IllegalStateException("Privacy update unavailable")
        if (!allowed || activity.isDestroyed || activity.isFinishing) {
            AdStage.PRIVACY_BLOCKED.record()
            return null
        }
        val app = activity.applicationContext
        if (!readiness.awaitReady { onReady -> MobileAds.initialize(app) { onReady() } }) {
            AdStage.SETUP_TIMEOUT.record()
            // Retry transient SDK timeouts separately from a declined privacy form.
            throw IllegalStateException("Initialization timed out")
        }
        return GoogleNativeAdapter(activity)
    }
    suspend fun loadReward(activity: Activity): RewardVideo? {
        val info = UserMessagingPlatform.getConsentInformation(activity)
        if (!info.canRequestAds() || BuildConfig.REWARDED_UNIT.isBlank()) return null
        val result = CompletableDeferred<RewardVideo?>()
        com.google.android.gms.ads.rewarded.RewardedAd.load(activity, BuildConfig.REWARDED_UNIT,
            AdRequest.Builder().build(), object : com.google.android.gms.ads.rewarded.RewardedAdLoadCallback() {
                override fun onAdFailedToLoad(error: LoadAdError) { result.complete(null) }
                override fun onAdLoaded(ad: com.google.android.gms.ads.rewarded.RewardedAd) {
                    result.complete(RewardVideo { intent ->
                        if (!info.canRequestAds() || activity.isFinishing || activity.isDestroyed) return@RewardVideo RewardPlayback.FAILED
                        val closed = CompletableDeferred<RewardPlayback>()
                        var completed = false
                        ad.setServerSideVerificationOptions(
                            com.google.android.gms.ads.rewarded.ServerSideVerificationOptions.Builder()
                                .setCustomData(intent).build())
                        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                            override fun onAdFailedToShowFullScreenContent(error: AdError) { closed.complete(RewardPlayback.FAILED) }
                            override fun onAdDismissedFullScreenContent() {
                                closed.complete(if (completed) RewardPlayback.COMPLETED else RewardPlayback.DISMISSED)
                            }
                        }
                        ad.show(activity) { completed = true }
                        closed.await()
                    })
                }
            })
        return try { result.await() } finally { result.cancel() }
    }

    suspend fun loadWelcome(activity: Activity): WelcomeAd? {
        val unit = BuildConfig.WELCOME_AD_UNIT
        if (unit.isBlank()) return null
        val info = UserMessagingPlatform.getConsentInformation(activity)
        if (!info.canRequestAds()) return null
        val result = CompletableDeferred<WelcomeAd?>()
        InterstitialAd.load(activity, unit, AdRequest.Builder().build(), object : InterstitialAdLoadCallback() {
            override fun onAdFailedToLoad(error: LoadAdError) {
                result.complete(null)
            }

            override fun onAdLoaded(ad: InterstitialAd) {
                result.complete(WelcomeAd { displayed, failed ->
                    if (!info.canRequestAds()) {
                        failed.run()
                    } else {
                        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                            override fun onAdShowedFullScreenContent() = displayed.run()
                            override fun onAdFailedToShowFullScreenContent(error: AdError) = failed.run()
                            override fun onAdImpression() { AdStage.SDK_IMPRESSION.record() }
                        }
                        ad.show(activity)
                    }
                })
            }
        })
        return try { result.await() } finally { result.cancel() }
    }

    fun privacy(activity: Activity, onClosed: () -> Unit) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { onClosed() }
    }
}

internal class GoogleNativeAdapter(private val context: Context) : NativeAdAdapter {
    override val provider = "admob"

    override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult = awaitCreative { finish ->
        check(Looper.myLooper() == Looper.getMainLooper())
        if (!UserMessagingPlatform.getConsentInformation(context).canRequestAds()) {
            AdStage.PRIVACY_BLOCKED.record(placement)
            finish(null)
            return@awaitCreative
        }
        val loader = AdLoader.Builder(context, BuildConfig.NATIVE_UNIT)
            .forNativeAd { ad ->
                finish(ProviderCreative(placement, bind = { host ->
                    val root = NativeAdView(host)
                    val column = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
                    root.addView(column)
                    // The SDK overlays AdChoices in the top corner of the native view.
                    column.line("Ad")
                    root.headlineView = column.line(ad.headline.orEmpty())
                    ad.icon?.drawable?.let { icon ->
                        root.iconView = ImageView(host).apply {
                            setImageDrawable(icon)
                            column.addView(this, host.dp(48), host.dp(48))
                        }
                    }
                    ad.advertiser?.let { root.advertiserView = column.line(it) }
                    ad.body?.let { root.bodyView = column.line(it) }
                    ad.mediaContent?.let { media ->
                        root.mediaView = MediaView(host).apply {
                            mediaContent = media
                            column.addView(this, LinearLayout.LayoutParams.MATCH_PARENT, host.dp(180))
                        }
                    }
                    ad.callToAction?.let { root.callToActionView = column.line(it) }
                    root.setNativeAd(ad)
                    root
                }, release = { bound ->
                    (bound as? NativeAdView)?.destroy()
                    ad.destroy()
                }))
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(error: LoadAdError) {
                    val stage = when (error.code) {
                        AdRequest.ERROR_CODE_NO_FILL -> AdStage.NO_FILL
                        AdRequest.ERROR_CODE_NETWORK_ERROR -> AdStage.NETWORK_ERROR
                        AdRequest.ERROR_CODE_INVALID_REQUEST -> AdStage.INVALID_REQUEST
                        else -> AdStage.LOAD_FAILED
                    }
                    stage.record(placement)
                    finish(null)
                }
                override fun onAdImpression() = AdStage.SDK_IMPRESSION.record(placement)
            })
            .build()
        AdStage.SDK_LOAD.record(placement)
        loader.loadAd(AdRequest.Builder().build())
    }
}
