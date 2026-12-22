package au.datacube.app.monetization

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProviderSdkContractTest {
    private object Creative : NativeAdCreative {
        @androidx.compose.runtime.Composable override fun Content() {}
        override fun close() {}
    }

    private class LocalAdapter(override val provider: String) : NativeAdAdapter {
        val placements = mutableListOf<NativeAdPlacement>()
        override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult {
            placements += placement
            return NativeAdRequestResult.Loaded(Creative)
        }
    }

    private val fixture = NativeAdEligibility(
        providerReady = true, networkAllowed = true, membershipAllowed = true,
        online = true, foreground = true, adFree = false, busy = false
    )

    // Use the actual router with a debug-only configuration and an in-process adapter.
    private suspend fun simulate(
        router: NativeAdRouter, channel: DistributionAdChannel,
        placement: NativeAdPlacement, state: NativeAdEligibility
    ): NativeAdRequestResult = router.request(
        NativeAdConfiguration(channel, channel.provider, AdServingMode.ISOLATED_TEST), placement, state
    )

    @Test fun unavailableAndThrowingProviderNeverFallBackToOtherEdition() = runBlocking {
        org.junit.Assume.assumeTrue(au.datacube.app.BuildConfig.DEBUG)
        val other = LocalAdapter("admob")
        val failed = object : NativeAdAdapter {
            override val provider = "startio"
            override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult =
                throw java.io.IOException("test provider unavailable")
        }
        val result = simulate(NativeAdRouter(listOf(failed, other)), DistributionAdChannel.WEBSITE, NativeAdPlacement.HOME, fixture)
        assertEquals(NativeAdRequestResult.UNAVAILABLE, result)
        assertTrue(other.placements.isEmpty())
    }

    @Test fun isolatedProviderRoutingAndEligibility() = runBlocking {
        org.junit.Assume.assumeTrue(au.datacube.app.BuildConfig.DEBUG)
        val website = LocalAdapter("startio")
        val oppo = LocalAdapter("admob")
        val router = NativeAdRouter(listOf(website, oppo))
        assertEquals(NativeAdRequestResult.Loaded(Creative), simulate(router, DistributionAdChannel.WEBSITE, NativeAdPlacement.HOME, fixture))
        assertEquals(NativeAdRequestResult.Loaded(Creative), simulate(router, DistributionAdChannel.OPPO, NativeAdPlacement.SETTINGS, fixture))
        assertEquals(NativeAdRequestResult.DISABLED, simulate(router, DistributionAdChannel.DEVELOPMENT, NativeAdPlacement.HOME, fixture))
        for (channel in listOf(DistributionAdChannel.WEBSITE, DistributionAdChannel.OPPO)) {
            for (placement in listOf(NativeAdPlacement.CHAT, NativeAdPlacement.AUTH, NativeAdPlacement.READER, NativeAdPlacement.PLAYBACK)) {
                assertEquals(NativeAdRequestResult.NOT_ELIGIBLE, simulate(router, channel, placement, fixture))
            }
            for (state in listOf(fixture.copy(membershipAllowed = false), fixture.copy(networkAllowed = false),
                fixture.copy(providerReady = false), fixture.copy(adFree = true), fixture.copy(online = false),
                fixture.copy(foreground = false), fixture.copy(busy = true))) {
                assertEquals(NativeAdRequestResult.NOT_ELIGIBLE, simulate(router, channel, NativeAdPlacement.HOME, state))
            }
            assertEquals(NativeAdRequestResult.DISABLED,
                router.request(NativeAdConfiguration.forChannel(channel), NativeAdPlacement.HOME, fixture))
        }
        assertEquals(listOf(NativeAdPlacement.HOME), website.placements)
        assertEquals(listOf(NativeAdPlacement.SETTINGS), oppo.placements)
        assertEquals(NativeAdRequestResult.UNAVAILABLE,
            simulate(NativeAdRouter(listOf(website)), DistributionAdChannel.OPPO, NativeAdPlacement.HOME, fixture))
    }
}
