package au.datacube.app.monetization

/** Policy only: the provider must still supply an approved native ad and consent state. */
enum class NativeAdPlacement { HOME, DOCUMENT_OVERVIEW, SETTINGS, CHAT, READER, AUTH, PLAYBACK }

data class NativeAdEligibility(
    val providerReady: Boolean,
    val networkAllowed: Boolean,
    val membershipAllowed: Boolean,
    val online: Boolean,
    val foreground: Boolean,
    val adFree: Boolean,
    val busy: Boolean
)

object NativeAdPolicy {
    fun allowsLocalPromotion(placement: NativeAdPlacement, state: NativeAdEligibility): Boolean =
        !state.networkAllowed && state.membershipAllowed && !state.adFree && state.foreground && !state.busy &&
            placement in setOf(NativeAdPlacement.HOME, NativeAdPlacement.DOCUMENT_OVERVIEW, NativeAdPlacement.SETTINGS)

    fun allows(placement: NativeAdPlacement, state: NativeAdEligibility): Boolean =
        placement in setOf(NativeAdPlacement.HOME, NativeAdPlacement.DOCUMENT_OVERVIEW, NativeAdPlacement.SETTINGS) &&
            state.providerReady && state.networkAllowed && state.membershipAllowed &&
            state.online && state.foreground && !state.adFree && !state.busy
}
