package au.datacube.app.monetization

/** Provider implementations live in separate distribution source sets. */
internal interface NativeAdAdapter {
    val provider: String
    suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult
}

internal sealed interface NativeAdRequestResult {
    data object DISABLED : NativeAdRequestResult
    data object NOT_ELIGIBLE : NativeAdRequestResult
    data object UNAVAILABLE : NativeAdRequestResult
    data class Loaded(val creative: NativeAdCreative) : NativeAdRequestResult
}

/** The provider owns view binding and impression tracking. The screen owns
 * this single load until it leaves composition or eligibility is withdrawn. */
internal interface NativeAdCreative : AutoCloseable {
    @androidx.compose.runtime.Composable fun Content()
    suspend fun awaitBindingFailure() { kotlinx.coroutines.awaitCancellation() }
}

internal class NativeAdRouter(adapters: List<NativeAdAdapter> = emptyList()) {
    private val byProvider = adapters.associateBy { it.provider }
    init { require(byProvider.size == adapters.size) { "Duplicate ad provider" } }

    // Never fall back to the other distribution channel's ad provider.
    internal fun adapterFor(channel: DistributionAdChannel): NativeAdAdapter? =
        channel.provider?.let { byProvider[it] }

    suspend fun request(config: NativeAdConfiguration, placement: NativeAdPlacement,
        state: NativeAdEligibility): NativeAdRequestResult {
        when (NativeAdGate.availability(config, placement, state)) {
            NativeAdAvailability.DISABLED -> return NativeAdRequestResult.DISABLED
            NativeAdAvailability.NOT_ELIGIBLE -> return NativeAdRequestResult.NOT_ELIGIBLE
            NativeAdAvailability.AVAILABLE -> Unit
        }
        val adapter = adapterFor(config.channel) ?: return NativeAdRequestResult.UNAVAILABLE
        return try {
            adapter.request(placement)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AdStage.REQUEST_EXCEPTION.record(placement)
            NativeAdRequestResult.UNAVAILABLE
        }
    }
}
