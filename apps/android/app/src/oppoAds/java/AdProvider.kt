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
    suspend fun prepare(activity: Activity): NativeAdAdapter? {
        val info = UserMessagingPlatform.getConsentInformation(activity)
        val ready = CompletableDeferred<Boolean>()
        info.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
            if (activity.isDestroyed || activity.isFinishing || !ready.isActive) ready.complete(false)
            else UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { error ->
                ready.complete(error == null && info.canRequestAds())
            }
        }, { ready.complete(false) })
        val allowed = try { ready.await() } finally { ready.cancel() }
        if (!allowed) return null
        val initialized = CompletableDeferred<Unit>()
        MobileAds.initialize(activity.applicationContext) { initialized.complete(Unit) }
        initialized.await()
        return GoogleNativeAdapter(activity)
    }
    fun privacy(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { }
    }
}

internal class GoogleNativeAdapter(private val context: Context) : NativeAdAdapter {
    override val provider = "admob"

    override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult = awaitCreative { finish ->
        check(Looper.myLooper() == Looper.getMainLooper())
        AdLoader.Builder(context, BuildConfig.NATIVE_UNIT)
            .forNativeAd { ad ->
                finish(ProviderCreative(bind = { host ->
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

