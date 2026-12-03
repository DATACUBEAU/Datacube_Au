package au.datacube.app.monetization

import android.content.Context
import android.os.Build

/** Best-effort current installer category, never a trusted identity or download count.
 * Browser/file-manager installs cannot prove that bytes came from our website. */
internal enum class ReportedInstallSource(val label: String) {
    OPPO("OPPO App Market (reported)"),
    UPTODOWN("Uptodown (reported)"),
    OTHER("Other installer (reported)"),
    UNKNOWN("Unknown installation source");

    companion object {
        fun fromInstaller(packageName: String?): ReportedInstallSource = when (packageName) {
            "com.heytap.market", "com.oppo.market" -> OPPO
            "com.uptodown" -> UPTODOWN
            null, "" -> UNKNOWN
            else -> OTHER
        }
    }
}

/** The build channel controls routing. Installer metadata is local diagnostic
 * context only: it may be absent, stale or changed by an update. */
internal data class DistributionInstallInfo(
    val channel: DistributionAdChannel,
    val installerPackage: String?
) {
    val reportedSource: ReportedInstallSource get() = ReportedInstallSource.fromInstaller(installerPackage)
    val installerLabel: String get() = reportedSource.label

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
