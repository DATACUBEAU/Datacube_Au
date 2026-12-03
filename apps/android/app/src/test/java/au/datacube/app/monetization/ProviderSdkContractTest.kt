package au.datacube.app.monetization

import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.nativead.NativeAd
import com.startapp.sdk.ads.nativead.StartAppNativeAd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Compile contracts only. These functions never construct or initialize an SDK,
 * and are never invoked. Tests use synthetic eligibility and local adapters. */
@Suppress("unused")
private interface AdMobNativeContract {
    fun loader(): AdLoader
    fun onNativeAd(ad: NativeAd)
}
@Suppress("unused")
private interface StartIoNativeContract {
    fun loader(): StartAppNativeAd
}

class ProviderSdkContractTest {
    private class LocalAdapter(override val provider: String) : NativeAdAdapter {
        val placements = mutableListOf<NativeAdPlacement>()
        override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult {
            placements += placement
            return NativeAdRequestResult.LOADED
        }
    }

    private val fixture = NativeAdEligibility(
        providerReady = true, consentAllowsAds = true, ageEligible = true,
        online = true, foreground = true, adFree = false, busy = false
    )

    // Simulation is test-source-only; it cannot enable the production gate.
    private suspend fun simulate(
        router: NativeAdRouter, channel: DistributionAdChannel,
        placement: NativeAdPlacement, state: NativeAdEligibility
    ): NativeAdRequestResult {
        val adapter = router.adapterFor(channel) ?: return NativeAdRequestResult.DISABLED
        if (!NativeAdPolicy.allows(placement, state)) return NativeAdRequestResult.NOT_ELIGIBLE
        return adapter.request(placement)
    }

    @Test fun isolatedProviderRoutingAndEligibility() = runBlocking {
        val website = LocalAdapter("startio")
        val oppo = LocalAdapter("admob")
        val router = NativeAdRouter(listOf(website, oppo))
        assertEquals(NativeAdRequestResult.LOADED, simulate(router, DistributionAdChannel.WEBSITE, NativeAdPlacement.HOME, fixture))
        assertEquals(NativeAdRequestResult.LOADED, simulate(router, DistributionAdChannel.OPPO, NativeAdPlacement.SETTINGS, fixture))
        assertEquals(NativeAdRequestResult.DISABLED, simulate(router, DistributionAdChannel.DEVELOPMENT, NativeAdPlacement.HOME, fixture))
        for (channel in listOf(DistributionAdChannel.WEBSITE, DistributionAdChannel.OPPO)) {
            for (placement in listOf(NativeAdPlacement.CHAT, NativeAdPlacement.AUTH, NativeAdPlacement.READER, NativeAdPlacement.PLAYBACK)) {
                assertEquals(NativeAdRequestResult.NOT_ELIGIBLE, simulate(router, channel, placement, fixture))
            }
            for (state in listOf(fixture.copy(ageEligible = false), fixture.copy(consentAllowsAds = false),
                fixture.copy(providerReady = false), fixture.copy(adFree = true), fixture.copy(online = false),
                fixture.copy(foreground = false), fixture.copy(busy = true))) {
                assertEquals(NativeAdRequestResult.NOT_ELIGIBLE, simulate(router, channel, NativeAdPlacement.HOME, state))
            }
            assertEquals(NativeAdRequestResult.DISABLED,
                router.request(NativeAdConfiguration.forChannel(channel), NativeAdPlacement.HOME, fixture))
        }
        assertEquals(listOf(NativeAdPlacement.HOME), website.placements)
        assertEquals(listOf(NativeAdPlacement.SETTINGS), oppo.placements)
        assertEquals(NativeAdRequestResult.DISABLED,
            simulate(NativeAdRouter(listOf(website)), DistributionAdChannel.OPPO, NativeAdPlacement.HOME, fixture))
    }
}
