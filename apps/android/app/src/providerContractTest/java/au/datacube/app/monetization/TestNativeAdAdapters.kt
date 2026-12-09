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
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAdView
import com.startapp.sdk.ads.nativead.NativeAdPreferences
import com.startapp.sdk.ads.nativead.StartAppNativeAd
import com.startapp.sdk.adsbase.Ad
import com.startapp.sdk.adsbase.StartAppSDK
import com.startapp.sdk.adsbase.adlisteners.AdEventListener
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine

/** SDK callbacks can arrive after a no-fill or cancellation. Only the first result is offered. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun awaitTestNativeAd(start: ((NativeAdCreative?) -> Unit) -> Unit): NativeAdRequestResult =
    suspendCancellableCoroutine { continuation ->
        val completed = AtomicBoolean()
        start { creative ->
            if (completed.compareAndSet(false, true)) {
                val result = creative?.let { NativeAdRequestResult.Loaded(it) } ?: NativeAdRequestResult.UNAVAILABLE
                continuation.resume(result, onCancellation = { creative?.close() })
            } else {
                creative?.close()
            }
        }
    }

/** Bind once when the slot becomes visible. Recycling the Home row reuses that SDK view. */
private class TestNativeCreative(
    private val bind: (Context) -> View,
    private val release: (View?) -> Unit
) : NativeAdCreative {
    private var view: View? = null
    private val closed = AtomicBoolean()

    @Composable override fun Content() {
        if (!closed.get()) {
            AndroidView(factory = { context -> view ?: bind(context).also { view = it } })
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val cleanup = Runnable {
            release(view)
            view = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) cleanup.run()
        else Handler(Looper.getMainLooper()).post(cleanup)
    }
}

private fun Context.dp(size: Int) = (resources.displayMetrics.density * size).roundToInt()

private fun LinearLayout.line(value: String): TextView =
    TextView(context).also { it.text = value; addView(it) }

/** The entry point exposes only Google's dedicated native test unit. */
internal class AdMobTestNativeAdapter(private val context: Context) : NativeAdAdapter {
    override val provider = "admob"

    override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult = awaitTestNativeAd { finish ->
        check(Looper.myLooper() == Looper.getMainLooper())
        AdLoader.Builder(context, "ca-app-pub-3940256099942544/2247696110")
            .forNativeAd { ad ->
                finish(TestNativeCreative(bind = { host ->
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
                override fun onAdFailedToLoad(error: LoadAdError) = finish(null)
            })
            .build()
            .loadAd(AdRequest.Builder().build())
    }
}

/** The isolated host must initialize the SDK separately with authorized test settings. */
internal class StartIoTestNativeAdapter(private val context: Context) : NativeAdAdapter {
    override val provider = "startio"

    override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult = awaitTestNativeAd { finish ->
        check(Looper.myLooper() == Looper.getMainLooper())
        StartAppSDK.setTestAdsEnabled(true)
        val loader = StartAppNativeAd(context)
        loader.setPreferences(NativeAdPreferences().setAdsNumber(1).setAutoBitmapDownload(true))
        val accepted = loader.loadAd(object : AdEventListener {
            override fun onFailedToReceiveAd(ad: Ad?) = finish(null)
            override fun onReceiveAd(ad: Ad) {
                val asset = loader.nativeAds.firstOrNull()
                if (asset == null) {
                    finish(null)
                    return
                }
                val privacy = StartAppNativeAd.getPrivacyURL()?.let(Uri::parse)
                if (privacy?.scheme != "https" || privacy.host.isNullOrBlank()) {
                    finish(null)
                    return
                }
                finish(TestNativeCreative(bind = { host ->
                    val column = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
                    val privacyButton = column.line("Start.io ad privacy")
                    privacyButton.setOnClickListener {
                        try {
                            host.startActivity(Intent(Intent.ACTION_VIEW, privacy).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: ActivityNotFoundException) { /* No browser on this test device. */ }
                    }
                    val title = column.line(asset.title.orEmpty())
                    val image = ImageView(host)
                    asset.imageBitmap?.let { bitmap ->
                        image.setImageBitmap(bitmap)
                        column.addView(image, LinearLayout.LayoutParams.MATCH_PARENT, host.dp(150))
                    }
                    asset.description?.let(column::line)
                    val callToAction = asset.callToAction?.let(column::line)
                    // The privacy control is independent of the SDK's advertiser click targets.
                    asset.registerViewForInteraction(column, listOfNotNull(title, callToAction))
                    column
                }, release = { if (it != null) asset.unregisterView() }))
            }
        })
        if (!accepted) finish(null)
    }
}
