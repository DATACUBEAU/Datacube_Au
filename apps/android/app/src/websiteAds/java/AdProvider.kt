package au.datacube.app.monetization

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.widget.ImageView
import com.startapp.sdk.ads.nativead.NativeAdPreferences
import com.startapp.sdk.ads.nativead.StartAppNativeAd
import com.startapp.sdk.adsbase.Ad
import com.startapp.sdk.adsbase.StartAppSDK
import com.startapp.sdk.adsbase.adlisteners.AdEventListener
import com.startapp.sdk.adsbase.adlisteners.AdDisplayListener

import au.datacube.app.BuildConfig
import android.app.Activity

private fun Ad?.loadFailure(fallback: Ad, format: AdFormat, placement: NativeAdPlacement? = null): AdLoadFailure {
    val reason = AdLoadFailure.from(runCatching {
        this?.errorMessage?.takeIf { it.isNotBlank() } ?: fallback.errorMessage
    }.getOrNull())
    DeliveryTrace.failure(format, reason, placement)
    return reason
}

internal object AdProvider {
    suspend fun loadReward(activity: Activity): RewardVideo? {
        val ad = com.startapp.sdk.adsbase.StartAppAd(activity)
        val loaded = kotlinx.coroutines.CompletableDeferred<Boolean>()
        try {
            ad.loadAd(com.startapp.sdk.adsbase.StartAppAd.AdMode.REWARDED_VIDEO, object : AdEventListener {
                override fun onReceiveAd(received: Ad) { loaded.complete(true) }
                override fun onFailedToReceiveAd(failed: Ad?) {
                    if (loaded.isActive) failed.loadFailure(ad, AdFormat.VIDEO)
                    loaded.complete(false)
                }
            })
            if (!loaded.await()) return null
        } finally { loaded.cancel() }
        return RewardVideo {
            if (activity.isFinishing || activity.isDestroyed) return@RewardVideo RewardPlayback.FAILED
            val displayed = kotlinx.coroutines.CompletableDeferred<Unit>()
            val completed = kotlinx.coroutines.CompletableDeferred<Unit>()
            val closed = kotlinx.coroutines.CompletableDeferred<Boolean>()
            var showing = false
            try {
                ad.setVideoListener { if (displayed.isCompleted) completed.complete(Unit) }
                showing = ad.showAd(object : AdDisplayListener {
                    override fun adDisplayed(ad: Ad) { displayed.complete(Unit) }
                    override fun adClicked(ad: Ad) {}
                    override fun adNotDisplayed(ad: Ad) { closed.complete(false) }
                    override fun adHidden(ad: Ad) { closed.complete(true) }
                })
                when {
                    !showing || !closed.await() -> RewardPlayback.FAILED
                    // Allow for dispatch order when both callbacks are queued together.
                    kotlinx.coroutines.withTimeoutOrNull(1000L) { completed.await() } != null ->
                        RewardPlayback.COMPLETED
                    else -> RewardPlayback.DISMISSED
                }
            } finally {
                ad.setVideoListener(null)
                if (showing && !closed.isCompleted) ad.close()
                displayed.cancel()
                completed.cancel()
                closed.cancel()
            }
        }
    }
    private val readiness = AdReadiness()
    suspend fun prepare(activity: Activity): NativeAdAdapter? {
        val app = activity.applicationContext
        val ready = readiness.awaitReady { onReady ->
            com.startapp.sdk.adsbase.StartAppAd.disableSplash()
            StartAppSDK.initParams(app, BuildConfig.NATIVE_APP_ID)
                .setReturnAdsEnabled(false)
                .setCallback { onReady() }
                .init()
            // Never infer permission to personalize from a free membership.
            StartAppSDK.setUserConsent(app, "pas", System.currentTimeMillis(), false)
        }
        if (!ready) {
            AdStage.SETUP_TIMEOUT.record()
            return null
        }
        return StartIoNativeAdapter(activity)
    }
    suspend fun loadWelcome(activity: Activity): WelcomeAd? {
        val ad = com.startapp.sdk.adsbase.StartAppAd(activity)
        val result = kotlinx.coroutines.CompletableDeferred<WelcomeAd?>()
        ad.loadAd(object : AdEventListener {
            override fun onReceiveAd(received: Ad) {
                result.complete(WelcomeAd { displayed, failed ->
                    WelcomeDisplay.show(ad, displayed, failed)
                })
            }
            override fun onFailedToReceiveAd(failed: Ad?) {
                if (result.isActive) failed.loadFailure(ad, AdFormat.WELCOME)
                result.complete(null)
            }
        })
        return try { result.await() } finally { result.cancel() }
    }

    fun privacy(activity: Activity, @Suppress("UNUSED_PARAMETER") onClosed: () -> Unit) {
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.start.io/policy/privacy-policy/")))
    }
}

internal class StartIoNativeAdapter(private val context: Context) : NativeAdAdapter {
    override val provider = "startio"

    override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult =
        loadWithNetworkRetry(placement, { context.online() }) { failed -> load(placement, failed) }

    private suspend fun load(
        placement: NativeAdPlacement, failed: (AdLoadFailure) -> Unit
    ): NativeAdRequestResult = awaitCreative { finish ->
        check(Looper.myLooper() == Looper.getMainLooper())
        val loader = StartAppNativeAd(context)
        loader.setPreferences(NativeAdPreferences().setAdsNumber(1)
            .setPrimaryImageSize(4).setSecondaryImageSize(2).setAutoBitmapDownload(true))
        AdStage.SDK_LOAD.record(placement)
        val accepted = loader.loadAd(object : AdEventListener {
            override fun onFailedToReceiveAd(ad: Ad?) {
                failed(ad.loadFailure(loader, AdFormat.NATIVE, placement))
                finish(null)
            }
            override fun onReceiveAd(ad: Ad) {
                val asset = loader.nativeAds?.firstOrNull()
                val title = asset?.title
                if (asset == null || title.isNullOrBlank()) {
                    AdStage.EMPTY.record(placement)
                    finish(null)
                    return
                }
                val privacy = runCatching { StartAppNativeAd.getPrivacyURL()?.let(Uri::parse) }
                    .getOrNull()?.takeIf { it.scheme == "https" && !it.host.isNullOrBlank() }
                    ?: Uri.parse("https://www.start.io/policy/privacy-policy/")
                finish(ProviderCreative(placement, bind = { assets ->
                    val host = assets.context
                    asset.secondaryImageBitmap?.let { assets.icon.setImageBitmap(it) }
                    assets.populate(title, null, asset.description, asset.callToAction)
                    val targets = mutableListOf<View>(assets.headline)
                    if (assets.action.visibility == View.VISIBLE) targets.add(assets.action)
                    asset.imageBitmap?.let { bitmap ->
                        val image = ImageView(host).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setImageBitmap(bitmap)
                        }
                        assets.attachMedia(image, bitmap.width.toFloat() / bitmap.height)
                        targets.add(image)
                    }
                    assets.privacy.text = "Ad privacy"
                    assets.privacy.visibility = View.VISIBLE
                    assets.privacy.setOnClickListener {
                        try {
                            host.startActivity(Intent(Intent.ACTION_VIEW, privacy).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: ActivityNotFoundException) { /* No browser on this test device. */ }
                    }
                    // Disclosure, privacy, close and whitespace are never advertiser targets.
                    asset.registerViewForInteraction(assets, targets)
                    assets
                }, release = { if (it != null) asset.unregisterView() }))
            }
        })
        if (!accepted) {
            AdStage.REJECTED.record(placement)
            finish(null)
        }
    }
}
