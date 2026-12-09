package au.datacube.app.monetization

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NativeAdRouterTest {
    private class Fake(override val provider: String) : NativeAdAdapter {
        var requests = 0
        override suspend fun request(placement: NativeAdPlacement): NativeAdRequestResult {
            requests++
            return NativeAdRequestResult.UNAVAILABLE
        }
    }
    private val eligible = NativeAdEligibility(true, true, true, true, true, false, false)

    @Test fun channelSelectionNeverCrossesProviderBoundaries() {
        val website = Fake("startio")
        val store = Fake("admob")
        val router = NativeAdRouter(listOf(website, store))
        assertSame(website, router.adapterFor(DistributionAdChannel.WEBSITE))
        assertSame(store, router.adapterFor(DistributionAdChannel.OPPO))
        assertNull(router.adapterFor(DistributionAdChannel.DEVELOPMENT))
        assertNull(NativeAdRouter(listOf(website)).adapterFor(DistributionAdChannel.OPPO))
        assertNull(NativeAdRouter(listOf(store)).adapterFor(DistributionAdChannel.WEBSITE))
    }

    @Test fun disabledBuildsNeverInvokeEvenInjectedFakeAdapters() = runBlocking {
        val website = Fake("startio")
        val store = Fake("admob")
        val router = NativeAdRouter(listOf(website, store))
        for (channel in DistributionAdChannel.entries) {
            for (placement in NativeAdPlacement.entries) {
                assertEquals(NativeAdRequestResult.DISABLED,
                    router.request(NativeAdConfiguration.forChannel(channel), placement, eligible))
            }
        }
        assertEquals(NativeAdRequestResult.DISABLED, router.request(
            NativeAdConfiguration(DistributionAdChannel.OPPO, "startio"), NativeAdPlacement.HOME, eligible))
        assertEquals(0, website.requests)
        assertEquals(0, store.requests)
    }

    @Test fun installerMetadataCannotChangeTheDeclaredChannel() {
        val website = DistributionInstallInfo(DistributionAdChannel.WEBSITE, "example.store")
        val store = DistributionInstallInfo(DistributionAdChannel.OPPO, null)
        assertEquals("startio", website.channel.provider)
        assertEquals("admob", store.channel.provider)
        assertEquals(ReportedInstallSource.OTHER, website.reportedSource)
        assertEquals(ReportedInstallSource.UNKNOWN, store.reportedSource)
    }

    @Test fun storeAttributionNeverOverridesBuildChannelOrInventsWebsiteOrigin() {
        for (pkg in listOf("com.heytap.market", "com.oppo.market")) {
            val info = DistributionInstallInfo(DistributionAdChannel.WEBSITE, pkg)
            assertEquals(ReportedInstallSource.OPPO, info.reportedSource)
            assertEquals("startio", info.channel.provider)
        }
        val uptodown = DistributionInstallInfo(DistributionAdChannel.WEBSITE, "com.uptodown")
        assertEquals(ReportedInstallSource.UPTODOWN, uptodown.reportedSource)
        assertEquals("startio", uptodown.channel.provider)
        assertEquals(ReportedInstallSource.OTHER, ReportedInstallSource.fromInstaller("com.android.chrome"))
        assertEquals(ReportedInstallSource.OTHER, ReportedInstallSource.fromInstaller("com.uptodown.fake"))
        assertEquals(ReportedInstallSource.UNKNOWN, ReportedInstallSource.fromInstaller(null))
        assertEquals("admob", DistributionInstallInfo(DistributionAdChannel.OPPO, "com.uptodown").channel.provider)
    }
}
