package au.datacube.app.monetization

import au.datacube.app.BuildConfig

enum class DistributionAdChannel(val provider: String?) {
    DEVELOPMENT(null),
    WEBSITE("startio"),
    OPPO("admob");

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
