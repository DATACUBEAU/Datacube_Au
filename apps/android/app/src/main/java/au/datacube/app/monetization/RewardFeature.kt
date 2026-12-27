package au.datacube.app.monetization

/** Shared wire identities. Only V1 signed offline leases use the legacy maximum.
 * Online balances and refill deadlines come exclusively from the rewards API. */
enum class RewardFeature(val wire: String, val label: String, val maximum: Int) {
    PODCAST("podcast", "podcast generations", 1800),
    IMAGE("image", "image attachments", 10),
    VOICE("voice", "voice notes", 10)
}
