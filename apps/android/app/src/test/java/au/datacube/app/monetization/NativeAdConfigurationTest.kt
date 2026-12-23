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

    @Test fun firstImportOnlyConsumesAnOpportunityOnSuccess() {
        assertEquals(ImportAdDecision.IGNORE, importAdDecision(0, false, false, true))
        assertEquals(ImportAdDecision.OFFER, importAdDecision(1, false, false, true))
        assertEquals(ImportAdDecision.OFFER, importAdDecision(7, false, false, true))
        assertEquals(ImportAdDecision.IGNORE, importAdDecision(1, true, false, true))
        assertEquals(ImportAdDecision.SKIP, importAdDecision(1, false, true, true))
        assertEquals(ImportAdDecision.SKIP, importAdDecision(1, false, false, false))
    }

    @Test fun welcomeTicketHasAnExpiryAndOneTerminalResult() {
        val ticket = WelcomeTicket("ad", 100L)
        assertFalse(ticket.resolve())
        assertNull(ticket.take(99L))
        assertEquals("ad", ticket.take(101L))
        assertNull(ticket.take(102L))
        assertTrue(ticket.resolve())
        assertFalse(ticket.resolve())
        val stale = WelcomeTicket("old", 100L)
        assertNull(stale.take(100L + WelcomeTicket.MAX_AGE_MS))
        assertFalse(stale.resolve())
    }

    @Test fun pendingWelcomeRetriesOnlyAtTheNextSuccessfulImport() {
        assertEquals(ImportAdDecision.OFFER, importAdDecision(1, false, true, true, pending = true))
        assertEquals(ImportAdDecision.IGNORE, importAdDecision(0, false, true, true, pending = true))
        assertEquals(ImportAdDecision.SKIP, importAdDecision(1, false, true, false, pending = true))
        assertEquals(ImportAdDecision.IGNORE, importAdDecision(1, true, true, true, pending = true))
    }

    @Test fun welcomeAndNativeAdsShareEligibility() {
        assertTrue(NativeAdPolicy.mayRequest(eligible))
        val denied = listOf(eligible.copy(networkAllowed = false), eligible.copy(adFree = true),
            eligible.copy(membershipAllowed = false), eligible.copy(providerReady = false),
            eligible.copy(online = false), eligible.copy(foreground = false), eligible.copy(busy = true))
        for (state in denied) {
            assertFalse(NativeAdPolicy.mayRequest(state))
            for (placement in NativeAdPlacement.entries) assertFalse(NativeAdPolicy.allows(placement, state))
        }
    }
}
