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
    fun allows(placement: NativeAdPlacement, state: NativeAdEligibility): Boolean =
        placement in setOf(NativeAdPlacement.HOME, NativeAdPlacement.DOCUMENT_OVERVIEW, NativeAdPlacement.SETTINGS) &&
            mayRequest(state)

    fun mayRequest(state: NativeAdEligibility): Boolean =
        state.providerReady && state.networkAllowed && state.membershipAllowed &&
        state.online && state.foreground && !state.adFree && !state.busy
}

internal enum class ImportAdDecision { IGNORE, SKIP, OFFER }

// One opportunity per account on this installation. Never interrupt a later task
// if the user left the importing screen, or reopen it on a subsequent upload.
internal fun importAdDecision(
    count: Int, handled: Boolean, existingLibrary: Boolean, sameScreen: Boolean
): ImportAdDecision = when {
    count <= 0 || handled -> ImportAdDecision.IGNORE
    existingLibrary || !sameScreen -> ImportAdDecision.SKIP
    else -> ImportAdDecision.OFFER
}
