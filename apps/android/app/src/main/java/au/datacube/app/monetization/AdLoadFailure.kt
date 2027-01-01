package au.datacube.app.monetization

import kotlinx.coroutines.delay

// Only enum names may enter the copied trace. SDK messages can include URLs and IDs.
internal enum class AdLoadFailure {
    NO_FILL, NETWORK_ERROR, TIMEOUT, NO_RESPONSE, EMPTY_RESPONSE, SERVING_DISABLED,
    INVALID_APP_ID, INVALID_REQUEST, ALREADY_LOADING, VIDEO_ERROR, UNKNOWN;

    companion object {
        fun from(message: String?): AdLoadFailure {
            val text = message.orEmpty().take(1024).lowercase().replace('_', ' ')
            return when {
                "serving ads disabled" in text -> SERVING_DISABLED
                "invalid app id" in text || "invalid appid" in text -> INVALID_APP_ID
                "no ad unit found" in text || "invalid request" in text -> INVALID_REQUEST
                "currently being loaded" in text -> ALREADY_LOADING
                "no fill" in text || "no ads to load" in text || "no ads available" in text -> NO_FILL
                "timeout" in text || "timed out" in text -> TIMEOUT
                "network not available" in text || "network problem" in text ||
                    "network error" in text || "unknownhostexception" in text ||
                    "unable to resolve host" in text -> NETWORK_ERROR
                "empty response" in text -> EMPTY_RESPONSE
                "no response" in text -> NO_RESPONSE
                "video error" in text || "video service pre cache failure" in text -> VIDEO_ERROR
                else -> UNKNOWN
            }
        }
    }
}

internal enum class AdFormat { NATIVE, VIDEO, WELCOME }

// The caller owns the lifecycle and total timeout. Never replay a show or reward.
internal suspend fun loadWithNetworkRetry(
    placement: NativeAdPlacement,
    online: () -> Boolean,
    pause: suspend () -> Unit = { delay(5_000L) },
    request: suspend (failed: (AdLoadFailure) -> Unit) -> NativeAdRequestResult
): NativeAdRequestResult {
    var retry = false
    val first = request { retry = it == AdLoadFailure.NETWORK_ERROR }
    if (!retry || first != NativeAdRequestResult.UNAVAILABLE) return first
    pause()
    if (!online()) return first
    AdStage.NETWORK_RETRY.record(placement)
    return request { }
}
