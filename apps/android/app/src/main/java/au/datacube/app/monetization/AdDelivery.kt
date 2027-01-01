package au.datacube.app.monetization

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Fixed codes only. Enable locally via adb shell setprop log.tag.AuDelivery DEBUG.
 * No account identifiers, SDK strings, content, remote upload or app storage.
 */
internal enum class AdStage {
    CONFIG_MISSING, CHECKING, OFFLINE, CHECK_FAILED, CHECK_TIMEOUT, CHECK_NETWORK_ERROR,
    CHECK_AUTH, CHECK_SESSION, SESSION_RECOVERY, SESSION_RESTORED, CHECK_HTTP, CHECK_DIRECT, CHECK_INVALID, ACCOUNT_EXCLUDED, EDITION_DISABLED,
    ELIGIBLE, PREPARING, PRIVACY_UPDATE_ERROR, PRIVACY_BLOCKED,
    READY, SETUP_UNAVAILABLE, SETUP_FAILED, SETUP_TIMEOUT, ACCOUNT_MISMATCH, GATE_BLOCKED,
    REQUEST, SDK_LOAD, REJECTED, LOAD_FAILED, EMPTY, NO_FILL, NETWORK_ERROR, INVALID_REQUEST,
    NETWORK_RETRY, REQUEST_TIMEOUT, REQUEST_EXCEPTION, WELCOME_REQUEST, WELCOME_READY, WELCOME_UNAVAILABLE,
    WELCOME_SHOW, WELCOME_FAILED, RECEIVED, BOUND, BIND_FAILED,
    VIDEO_LOAD_TIMEOUT, VIDEO_LOAD, VIDEO_READY, VIDEO_UNAVAILABLE, VIDEO_OPEN, VIDEO_TIMEOUT, VIDEO_FAILED, VIDEO_DISMISSED,
    VIDEO_COMPLETED, RECEIPT_PENDING, RECEIPT_VERIFIED,
    VISIBLE_BOUNDS, SDK_IMPRESSION, RELEASED, RELEASE_FAILED;

    fun record(placement: NativeAdPlacement? = null) {
        DeliveryTrace.add(this, placement)
        if (runCatching { Log.isLoggable("AuDelivery", Log.DEBUG) }.getOrDefault(false)) {
            Log.d("AuDelivery", "${placement?.name ?: "SESSION"} $name")
        }
    }
}

/** Main-thread callers share one initialization across navigation. A cancelled screen
 * stops waiting without cancelling SDK startup. Late callbacks own only their attempt. */
internal class AdReadiness(private val timeoutMs: Long = 75_000L) {
    private var pending: CompletableDeferred<Unit>? = null

    suspend fun awaitReady(start: (() -> Unit) -> Unit): Boolean {
        val signal = pending ?: CompletableDeferred<Unit>().also { next ->
            pending = next
            try {
                start { next.complete(Unit) }
            } catch (failure: Exception) {
                pending = null
                throw failure
            }
        }
        val ready = withTimeoutOrNull(timeoutMs) { signal.await() } != null
        if (!ready && pending === signal) pending = null
        return ready
    }
}
