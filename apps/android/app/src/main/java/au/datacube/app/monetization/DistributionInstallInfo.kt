package au.datacube.app.monetization

import android.content.Context
import android.os.Build

/** The build channel controls routing. Installer metadata is local diagnostic
 * context only: it may be absent, stale or changed by an update. */
internal data class DistributionInstallInfo(
    val channel: DistributionAdChannel,
    val installerPackage: String?
) {
    val installerLabel: String get() = installerPackage?.let { "Android-reported installer: $it" }
        ?: "Android-reported installer: unavailable"

    companion object {
        @Suppress("DEPRECATION")
        fun read(context: Context): DistributionInstallInfo {
            val manager = context.packageManager
            val installer = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    manager.getInstallSourceInfo(context.packageName).installingPackageName
                } else manager.getInstallerPackageName(context.packageName)
            }.getOrNull()?.takeIf { it.length in 1..255 && it.matches(Regex("[A-Za-z0-9_.]+")) }
            return DistributionInstallInfo(DistributionAdChannel.current(), installer)
        }
    }
}
