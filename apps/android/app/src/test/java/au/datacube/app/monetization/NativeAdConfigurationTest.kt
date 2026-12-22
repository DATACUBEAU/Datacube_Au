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
        val states = listOf(eligible, eligible.copy(membershipAllowed = false),
            eligible.copy(networkAllowed = false), eligible.copy(adFree = true),
            eligible.copy(online = false), eligible.copy(busy = true),
            eligible.copy(foreground = false), eligible.copy(providerReady = false))
        val allowed = states.map { NativeAdPolicy.allows(NativeAdPlacement.HOME, it) }
        assertEquals(listOf(true, false, false, false, false, false, false, false), allowed)
        for (placement in listOf(NativeAdPlacement.CHAT, NativeAdPlacement.READER,
            NativeAdPlacement.AUTH, NativeAdPlacement.PLAYBACK)) {
            assertFalse(NativeAdPolicy.allows(placement, eligible))
        }
    }

    @Test fun previousRefusalNeverStartsNetworkAdsOrRemovesFreeTierPromotions() {
        val local = eligible.copy(networkAllowed = false, providerReady = false, online = false)
        for (placement in NativeAdPlacement.entries) {
            assertFalse(NativeAdPolicy.allows(placement, local))
            assertEquals(placement in setOf(NativeAdPlacement.HOME, NativeAdPlacement.DOCUMENT_OVERVIEW,
                NativeAdPlacement.SETTINGS), NativeAdPolicy.allowsLocalPromotion(placement, local))
            for (blocked in listOf(local.copy(adFree = true), local.copy(membershipAllowed = false),
                local.copy(busy = true), local.copy(foreground = false), eligible)) {
                assertFalse(NativeAdPolicy.allowsLocalPromotion(placement, blocked))
            }
        }
    }
}
