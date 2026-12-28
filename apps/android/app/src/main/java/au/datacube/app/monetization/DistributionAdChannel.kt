package au.datacube.app.monetization

import au.datacube.app.BuildConfig

enum class DistributionAdChannel(val provider: String?) {
    DEVELOPMENT(null),
    WEBSITE("startio"),
    OPPO("admob");

    // The same decision drives foreground checks, playback, balances and the wire channel.
    // A misplaced build variable must never turn on unsupported rewards.
    internal fun supportsVerifiedRewards(debug: Boolean, unit: String) =
        !debug && this == OPPO && unit.isNotBlank()

    internal val verifiedRewards: Boolean get() =
        supportsVerifiedRewards(BuildConfig.DEBUG, BuildConfig.REWARDED_UNIT)

    val usesDirectUpdater: Boolean get() = this == WEBSITE
    val updateLabel: String get() = when (this) {
        WEBSITE -> "Official website updates"
        OPPO -> "OPPO App Market updates"
        DEVELOPMENT -> "Development build · no public updater"
    }

    companion object {
        fun fromBuildChannel(value: String): DistributionAdChannel = when (value) {
            "website" -> WEBSITE
            "oppo" -> OPPO
            else -> DEVELOPMENT
        }

        fun current(): DistributionAdChannel = fromBuildChannel(BuildConfig.DISTRIBUTION_CHANNEL)
    }
}
