package au.datacube.app.monetization

import org.junit.Assert.*
import org.junit.Test

class NativeAdConfigurationTest {
    private val eligible = NativeAdEligibility(true, true, true, true, true, false, false)

    @Test fun providerSelectionDoesNotActivateServing() {
        assertEquals("startio", NativeAdConfiguration.forChannel(DistributionAdChannel.WEBSITE).provider)
        assertEquals("admob", NativeAdConfiguration.forChannel(DistributionAdChannel.OPPO).provider)
        assertNull(NativeAdConfiguration.forChannel(DistributionAdChannel.DEVELOPMENT).provider)
        for (channel in DistributionAdChannel.entries) {
            val config = NativeAdConfiguration.forChannel(channel)
            for (placement in NativeAdPlacement.entries) {
                assertEquals(NativeAdAvailability.DISABLED,
                    NativeAdGate.availability(config, placement, eligible))
            }
        }
    }

    @Test fun isolatedConfigurationIsRejectedByReleaseVariants() {
        val config = NativeAdConfiguration(DistributionAdChannel.OPPO, "admob", AdServingMode.ISOLATED_TEST)
        val expected = if (au.datacube.app.BuildConfig.DEBUG) NativeAdAvailability.AVAILABLE
            else NativeAdAvailability.DISABLED
        assertEquals(expected, NativeAdGate.availability(config, NativeAdPlacement.HOME, eligible))
    }

    @Test fun testFixtureExercisesPolicyWithoutAnSdkOrNetwork() {
        // Pure simulation; these observations never issue or consume rewards.
        val states = listOf(eligible, eligible.copy(ageEligible = false),
            eligible.copy(consentAllowsAds = false), eligible.copy(adFree = true),
            eligible.copy(online = false), eligible.copy(busy = true),
            eligible.copy(foreground = false), eligible.copy(providerReady = false))
        val allowed = states.map { NativeAdPolicy.allows(NativeAdPlacement.HOME, it) }
        assertEquals(listOf(true, false, false, false, false, false, false, false), allowed)
        for (placement in listOf(NativeAdPlacement.CHAT, NativeAdPlacement.READER,
            NativeAdPlacement.AUTH, NativeAdPlacement.PLAYBACK)) {
            assertFalse(NativeAdPolicy.allows(placement, eligible))
        }
    }
}
