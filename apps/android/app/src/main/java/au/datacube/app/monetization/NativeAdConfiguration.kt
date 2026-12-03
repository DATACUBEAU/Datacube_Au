package au.datacube.app.monetization

/** Selection is not approval. There is intentionally no network adapter, live
 * placement ID, credential or runtime switch in this release. */
internal enum class AdServingMode { DISABLED }

internal data class NativeAdConfiguration(
    val channel: DistributionAdChannel,
    val provider: String?,
    val mode: AdServingMode = AdServingMode.DISABLED
) {
    companion object {
        fun forChannel(channel: DistributionAdChannel) =
            NativeAdConfiguration(channel, channel.provider)
        fun current() = forChannel(DistributionAdChannel.current())
    }
}

internal enum class NativeAdAvailability {
    DISABLED, NOT_ELIGIBLE, AVAILABLE
}

/** Testable policy boundary. A future approved provider may not make requests
 * solely because the distribution channel selects it. */
internal object NativeAdGate {
    fun availability(config: NativeAdConfiguration, placement: NativeAdPlacement,
        eligibility: NativeAdEligibility): NativeAdAvailability {
        if (config.mode == AdServingMode.DISABLED || config.provider == null || config.provider != config.channel.provider)
            return NativeAdAvailability.DISABLED
        if (!NativeAdPolicy.allows(placement, eligibility))
            return NativeAdAvailability.NOT_ELIGIBLE
        return NativeAdAvailability.AVAILABLE
    }
}
