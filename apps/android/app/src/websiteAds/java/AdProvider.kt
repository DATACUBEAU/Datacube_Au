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
import com.startapp.sdk.ads.nativead.NativeAdPreferences
import com.startapp.sdk.ads.nativead.StartAppNativeAd
import com.startapp.sdk.adsbase.Ad
import com.startapp.sdk.adsbase.StartAppSDK
import com.startapp.sdk.adsbase.adlisteners.AdEventListener
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine

import au.datacube.app.BuildConfig
import android.app.Activity

internal object AdProvider {
    private var initialized = false
    suspend fun prepare(activity: Activity): NativeAdAdapter {
        if (!initialized) {
            com.startapp.sdk.adsbase.StartAppAd.disableSplash()
            StartAppSDK.init(activity.applicationContext, BuildConfig.NATIVE_APP_ID, false)
            // Never infer permission to personalize from a free membership.
            StartAppSDK.setUserConsent(activity.applicationContext, "pas", System.currentTimeMillis(), false)
            StartAppSDK.enableReturnAds(false)
            initialized = true
        }
        return StartIoNativeAdapter(activity)
    }
    fun privacy(activity: Activity) {
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.start.io/policy/privacy-policy/")))
    }
}

internal class StartIoNativeAdapter(private val context: Context) : NativeAdAdapter {
    override val provider = "startio"

    override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult = awaitCreative { finish ->
        check(Looper.myLooper() == Looper.getMainLooper())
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
                val privacy = runCatching { StartAppNativeAd.getPrivacyURL()?.let(Uri::parse) }
                    .getOrNull()?.takeIf { it.scheme == "https" && !it.host.isNullOrBlank() }
                    ?: Uri.parse("https://www.start.io/policy/privacy-policy/")
                finish(ProviderCreative(bind = { host ->
                    val column = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
                    val privacyButton = column.line("Ad privacy")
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
