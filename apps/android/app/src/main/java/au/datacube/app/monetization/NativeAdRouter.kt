package au.datacube.app.monetization

/** Provider boundary for future independently reviewed SDK integrations.
 * No production implementation, SDK initialization, IDs or network calls exist. */
internal interface NativeAdAdapter {
    val provider: String
    suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult
}

internal enum class NativeAdRequestResult { DISABLED, NOT_ELIGIBLE, UNAVAILABLE, LOADED }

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
            NativeAdRequestResult.UNAVAILABLE
        }
    }
}
