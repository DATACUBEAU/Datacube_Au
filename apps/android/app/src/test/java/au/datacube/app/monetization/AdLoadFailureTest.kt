package au.datacube.app.monetization

import kotlinx.coroutines.*
import org.junit.Test

class AdLoadFailureTest {
    @Test fun mapsSdkMessagesWithoutGuessing() {
        val samples = mapOf(
            "Failed to load ad: NO FILL" to AdLoadFailure.NO_FILL,
            "No ads to load" to AdLoadFailure.NO_FILL,
            "No response" to AdLoadFailure.NO_RESPONSE,
            "Empty Response" to AdLoadFailure.EMPTY_RESPONSE,
            "network not available." to AdLoadFailure.NETWORK_ERROR,
            "serving ads disabled" to AdLoadFailure.SERVING_DISABLED,
            "Invalid App ID passed to init" to AdLoadFailure.INVALID_APP_ID,
            "Ad is currently being loaded" to AdLoadFailure.ALREADY_LOADING,
            "SocketTimeoutException" to AdLoadFailure.TIMEOUT,
            null to AdLoadFailure.UNKNOWN,
            "unknown response" to AdLoadFailure.UNKNOWN
        )
        samples.forEach { (text, reason) -> check(AdLoadFailure.from(text) == reason) }
    }

    @Test fun traceContainsOnlyFixedCodes() {
        DeliveryTrace.clear()
        try {
            val reason = AdLoadFailure.from("NO FILL https://example.invalid/private?token=secret")
            DeliveryTrace.failure(AdFormat.VIDEO, reason)
            DeliveryTrace.failure(AdFormat.WELCOME, AdLoadFailure.UNKNOWN)
            DeliveryTrace.failure(AdFormat.NATIVE, reason, NativeAdPlacement.HOME)
            check(DeliveryTrace.snapshot() ==
                "VIDEO/LOAD_FAILED/NO_FILL > WELCOME/LOAD_FAILED/UNKNOWN > HOME/LOAD_FAILED/NO_FILL")
        } finally { DeliveryTrace.clear() }
    }

    @Test fun retriesOnlyNetworkFailureOnceWhileOnline() = runBlocking {
        suspend fun attempts(reason: AdLoadFailure, online: Boolean): Int {
            var count = 0
            loadWithNetworkRetry(NativeAdPlacement.HOME, { online }, pause = {}) { fail ->
                count++
                fail(reason)
                NativeAdRequestResult.UNAVAILABLE
            }
            return count
        }
        check(attempts(AdLoadFailure.NETWORK_ERROR, true) == 2)
        check(attempts(AdLoadFailure.NETWORK_ERROR, false) == 1)
        check(attempts(AdLoadFailure.NO_FILL, true) == 1)
        check(attempts(AdLoadFailure.SERVING_DISABLED, true) == 1)
    }

    @Test fun cancellationDuringBackoffStopsRetry() = runBlocking {
        var calls = 0
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            loadWithNetworkRetry(NativeAdPlacement.SETTINGS, { true }) { fail ->
                calls++
                fail(AdLoadFailure.NETWORK_ERROR)
                NativeAdRequestResult.UNAVAILABLE
            }
        }
        check(task.isActive)
        task.cancelAndJoin()
        check(calls == 1)
    }
}
