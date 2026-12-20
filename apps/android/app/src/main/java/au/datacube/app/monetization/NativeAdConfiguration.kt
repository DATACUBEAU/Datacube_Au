package au.datacube.app.monetization

import au.datacube.app.BuildConfig

internal enum class AdServingMode { DISABLED, ISOLATED_TEST, LIVE }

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
        val allowed = when (config.mode) {
            AdServingMode.LIVE -> !BuildConfig.DEBUG && BuildConfig.NATIVE_APP_ID.isNotBlank() &&
                config.channel == DistributionAdChannel.current()
            AdServingMode.ISOLATED_TEST -> BuildConfig.DEBUG
            AdServingMode.DISABLED -> false
        }
        if (!allowed ||
            config.provider == null || config.provider != config.channel.provider)
            return NativeAdAvailability.DISABLED
        if (!NativeAdPolicy.allows(placement, eligibility))
            return NativeAdAvailability.NOT_ELIGIBLE
        return NativeAdAvailability.AVAILABLE
    }
}
