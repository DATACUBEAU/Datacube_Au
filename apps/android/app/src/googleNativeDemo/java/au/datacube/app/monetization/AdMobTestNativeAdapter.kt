package au.datacube.app.monetization

import android.content.Context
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
internal class TestNativeCreative(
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

internal fun Context.dp(size: Int) = (resources.displayMetrics.density * size).roundToInt()

internal fun LinearLayout.line(value: String): TextView =
    TextView(context).also { it.text = value; addView(it) }

/** The entry point exposes only Google's dedicated native test unit. */
internal class AdMobTestNativeAdapter(
    private val context: Context,
    private val onLoadError: (LoadAdError) -> Unit = {}
) : NativeAdAdapter {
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
                override fun onAdFailedToLoad(error: LoadAdError) {
                    onLoadError(error)
                    finish(null)
                }
            })
            .build()
            .loadAd(AdRequest.Builder().build())
    }
}
