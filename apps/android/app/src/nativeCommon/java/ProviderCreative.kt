package au.datacube.app.monetization

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine

/** SDK callbacks can arrive after a no-fill or cancellation. Only the first result is offered. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun awaitCreative(start: ((NativeAdCreative?) -> Unit) -> Unit): NativeAdRequestResult =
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
internal class ProviderCreative(
    private val placement: NativeAdPlacement,
    private val bind: (NativeAdLayout) -> View,
    private val release: (View?) -> Unit
) : NativeAdCreative {
    private val bindingFailed = kotlinx.coroutines.CompletableDeferred<Unit>()
    override suspend fun awaitBindingFailure() { bindingFailed.await() }
    private var visible = false
    private var view: View? = null
    private var layout: NativeAdLayout? = null
    private val closed = AtomicBoolean()

    @Composable override fun Content() {
        if (!closed.get()) {
            val colors = androidx.compose.material3.MaterialTheme.colorScheme
            AndroidView(
                factory = { context ->
                    // Compose owns the container. The SDK view lives only as
                    // long as this creative, even across lazy-list recycling.
                    val holder = FrameLayout(context)
                    try {
                        val child = view ?: NativeAdLayout(context).let { assets ->
                            layout = assets
                            bind(assets).also { view = it }
                        }
                        holder.addView(child, FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT)
                        AdStage.BOUND.record(placement)
                    } catch (_: Exception) {
                        AdStage.BIND_FAILED.record(placement)
                        bindingFailed.complete(Unit)
                    }
                    holder
                },
                update = { layout?.applyColors(colors) },
                onReset = null,
                onRelease = { holder -> holder.removeAllViews() },
                modifier = Modifier.fillMaxWidth().onGloballyPositioned { coordinates ->
                    // Visible layout bounds are never counted as an SDK impression.
                    if (!closed.get() && !bindingFailed.isCompleted && view != null && !visible &&
                        coordinates.isAttached && !coordinates.boundsInWindow().isEmpty) {
                        visible = true
                        AdStage.VISIBLE_BOUNDS.record(placement)
                    }
                }
            )
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val cleanup = Runnable {
            try {
                release(view)
                AdStage.RELEASED.record(placement)
            } catch (_: Exception) {
                AdStage.RELEASE_FAILED.record(placement)
            } finally {
                view = null
                layout = null
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) cleanup.run()
        else Handler(Looper.getMainLooper()).post(cleanup)
    }
}

internal fun Context.dp(size: Int) = (resources.displayMetrics.density * size).roundToInt()
