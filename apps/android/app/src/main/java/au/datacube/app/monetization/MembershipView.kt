package au.datacube.app.monetization

internal data class MembershipView(
    val account: String,
    val verified: LocalMembershipStatus? = null,
    val pending: String = "Checking…"
) {
    fun allowsAdsFor(activeAccount: String): Boolean =
        account == activeAccount && verified?.plan == "free" && verified.nativeAllowed

    val label: String get() = when (verified?.plan) {
        "free" -> "Free"
        "pro", "premium", "promo_pro", "admin" -> "Pro"
        else -> pending
    }
}
