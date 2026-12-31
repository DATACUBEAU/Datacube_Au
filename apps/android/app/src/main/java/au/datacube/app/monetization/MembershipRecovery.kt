package au.datacube.app.monetization

import java.io.IOException
import java.time.OffsetDateTime

/** Online account snapshot only. Never grants offline features. */
internal data class LocalMembershipStatus(
    val plan: String, val endsAt: String?, val checkedAt: String, val nativeAllowed: Boolean = false
)

internal open class MembershipHttpFailure(val status: Int) : Exception()

internal fun checkedMembership(plan: String, ends: String?, checked: String, eligible: Boolean): LocalMembershipStatus {
    require(plan in setOf("free", "pro", "promo_pro", "premium", "admin"))
    val asOf = OffsetDateTime.parse(checked).toInstant()
    val expiry = ends?.let { OffsetDateTime.parse(it).toInstant() }
    if (plan in setOf("pro", "promo_pro", "premium") && expiry != null) require(expiry.isAfter(asOf))
    return LocalMembershipStatus(plan, ends, checked, eligible && plan == "free")
}

// Only recover transport/outage failures. Never override an explicit policy,
// rejected credential, account mismatch or malformed membership snapshot.
internal fun resolveMembership(
    primary: () -> LocalMembershipStatus,
    recover: (Exception) -> LocalMembershipStatus
): LocalMembershipStatus = try {
    primary()
} catch (failure: IOException) {
    recover(failure)
} catch (failure: MembershipHttpFailure) {
    if (failure.status !in 500..599 && failure.status !in listOf(404, 408)) throw failure
    recover(failure)
}
