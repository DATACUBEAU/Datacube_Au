package au.datacube.app.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.FileProvider
import au.datacube.app.BuildConfig
import au.datacube.app.monetization.DistributionAdChannel
import java.io.File
import java.io.IOException
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class AndroidUpdateRelease(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val notes: String
)

enum class InstallStatus { OPENED_INSTALLER, PERMISSION_REQUIRED }

/** Opt-in APK transfers run in durable background work; installation remains user-controlled. */
object AndroidUpdateManager {
    private const val MAX_APK_BYTES = 500L * 1024 * 1024
    private const val MAX_MANIFEST_BYTES = 16 * 1024
    private const val MIN_FREE_RESERVE = 64L * 1024 * 1024
    private val releaseUrl = Regex(
        """https://github\.com/DATACUBEAU/Datacube_Au/releases/download/android-test-[a-f0-9]{12}/DataCube-AU-Android-arm64\.apk"""
    )
    private val checksumFormat = Regex("[a-f0-9]{64}")

    fun installedVersion(): Int = BuildConfig.VERSION_CODE

    /** HTTPS metadata only: a small public JSON served by the user's website. */
    suspend fun check(context: Context): AndroidUpdateRelease? = withContext(Dispatchers.IO) {
        if (!DistributionAdChannel.current().usesDirectUpdater) return@withContext null
        // Independent of authentication callbacks: use the official domain first,
        // fall back to independent GitHub release metadata when necessary.
        val origins = listOf("https://datacube.fabianodev.xyz", BuildConfig.AUTH_WEBSITE_URL.trimEnd('/')).distinct()
        val sources: List<suspend () -> AndroidUpdateRelease?> =
            origins.map { origin -> suspend { checkOrigin(origin) } } +
                listOf(suspend { GithubUpdateFallback.check(installedVersion(), ::parseManifest) })
        resolveUpdateSources(sources)
    }

    private suspend fun checkOrigin(origin: String): AndroidUpdateRelease? = withContext(Dispatchers.IO) {
        val url = URL(origin + "/api/android-update")
        require(url.protocol == "https") { "Update metadata requires HTTPS." }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 12_000
            requestMethod = "GET"
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (connection.responseCode == 404) error("No published APK metadata is available yet.")
            check(connection.responseCode == 200) { "Update server is unavailable." }
            val output = java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(2048)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    check(output.size() + n <= MAX_MANIFEST_BYTES) { "Update metadata is too large." }
                    output.write(buffer, 0, n)
                }
            }
            val release = parseManifest(JSONObject(output.toString(Charsets.UTF_8.name())))
            release.takeIf { it.versionCode > installedVersion() }
        } finally {
            connection.disconnect()
        }
    }

    internal fun parseManifest(json: JSONObject): AndroidUpdateRelease {
        require(json.optInt("schema") == 1) { "Unsupported update metadata." }
        val code = json.getInt("versionCode")
        val size = json.getLong("sizeBytes")
        val hash = json.getString("sha256").lowercase(Locale.ROOT)
        val link = json.getString("apkUrl")
        require(code in 4..2_100_000_000 && size in 1_000_000L..MAX_APK_BYTES &&
            checksumFormat.matches(hash) && releaseUrl.matches(link)) {
            "Update verification failed. Try again later."
        }
        return AndroidUpdateRelease(
            versionCode = code,
            versionName = json.optString("versionName", "Update $code").take(36),
            apkUrl = link,
            sizeBytes = size,
            sha256 = hash,
            notes = json.optString("notes", "").take(500)
        )
    }

    private fun updateFile(context: Context, release: AndroidUpdateRelease): File {
        val base = File(context.filesDir, "updates")
        check(base.isDirectory || base.mkdirs()) { "Cannot create persistent update storage." }
        return File(base, "datacube-${release.versionCode}.apk")
    }

    fun existingDownload(context: Context, release: AndroidUpdateRelease): Boolean {
        if (!DistributionAdChannel.current().usesDirectUpdater) return false
        val file = updateFile(context, release)
        val verified = context.getSharedPreferences("datacube_updates", Context.MODE_PRIVATE)
            .getString("verified_apk", null)
        return verified == "${release.versionCode}:${release.sha256}" && file.isFile && file.length() == release.sizeBytes
    }

    /** Full APK download starts only from an explicit user tap. */
    suspend fun download(
        context: Context,
        release: AndroidUpdateRelease,
        onProgress: suspend (Int) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        check(DistributionAdChannel.current().usesDirectUpdater) { "Updates are managed by your distribution channel." }
        require(release.versionCode > BuildConfig.VERSION_CODE &&
            releaseUrl.matches(release.apkUrl) &&
            release.sizeBytes in 1_000_000L..MAX_APK_BYTES &&
            checksumFormat.matches(release.sha256)) { "Invalid update request." }
        val destination = updateFile(context, release)
        if (destination.isFile) {
            if (destination.length() == release.sizeBytes && hashFile(destination) == release.sha256) {
                // Identical bytes will not fix a signer/version mismatch. Surface the
                // verification failure and keep valid files on reporting failures.
                try { verifyPackage(context, destination, release.versionCode) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { destination.delete(); throw failure }
                markVerified(context, release)
                onProgress(100)
                return@withContext destination
            }
            destination.delete()
        }
        val partial = File(destination.parentFile, destination.name + ".partial")
        if (partial.length() > release.sizeBytes) partial.delete()
        var received = partial.length()
        val available = StatFs(context.filesDir.absolutePath).availableBytes
        check(available >= release.sizeBytes - received + MIN_FREE_RESERVE) {
            "Not enough free space for this update. Free up storage and try again."
        }
        // A process/network interruption retains bytes. The immutable release URL,
        // exact Content-Range, final size, SHA-256 and package signer bind every retry.
        if (received < release.sizeBytes) {
            onProgress(-1)
            val connection = openDownloadConnection(release.apkUrl, received)
            try {
                val code = connection.responseCode
                check(connection.url.protocol == "https") { "Unsecured APK download refused." }
                if (code == 403 || code == 408 || code == 429 || code in 500..599) throw IOException("Update server temporarily unavailable (HTTP $code).")
                if (code == 416 && received > 0) {
                    partial.delete()
                    throw IOException("Server rejected resume; restarting safely.")
                }
                when (code) {
                    200 -> received = 0L
                    206 -> if (!validResumeRange(connection.getHeaderField("Content-Range"), received, release.sizeBytes)) {
                        partial.delete()
                        throw IOException("Server returned an invalid resume range. Restarting safely.")
                    }
                    else -> error("Could not download the verified update (HTTP $code).")
                }
                onProgress((100L * received / release.sizeBytes).toInt())
                var lastNotified = received
                connection.inputStream.buffered().use { input ->
                    FileOutputStream(partial, received > 0).buffered().use { out ->
                        val data = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(data)
                            if (n < 0) break
                            received += n
                            check(received <= release.sizeBytes) { "Update exceeds declared size." }
                            out.write(data, 0, n)
                            if (received - lastNotified >= 1024L * 1024 || received == release.sizeBytes) {
                                onProgress((100L * received / release.sizeBytes).toInt())
                                lastNotified = received
                            }
                        }
                    }
                }
            } finally { connection.disconnect() }
        }
        if (partial.length() != release.sizeBytes) throw IOException("Update download interrupted. Saved bytes will resume.")
        onProgress(100)
        if (hashFile(partial) != release.sha256) {
            partial.delete()
            error("The update failed its SHA-256 check. Download it again.")
        }
        check(partial.renameTo(destination)) { "Could not finalize the verified APK." }
        try { verifyPackage(context, destination, release.versionCode) }
        catch (failure: Exception) { destination.delete(); throw failure }
        markVerified(context, release)
        destination
    }

    /** Follow only official HTTPS release redirects; reopen from the immutable
     * GitHub URL on retry so expired signed CDN links are never persisted. */
    internal fun trustedDownloadUrl(url: URL): Boolean =
        url.protocol == "https" && url.host.lowercase(Locale.ROOT) in setOf(
            "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com") &&
            url.userInfo == null && (url.port == -1 || url.port == 443)

    private suspend fun openDownloadConnection(address: String, offset: Long): HttpURLConnection {
        var url = URL(address)
        repeat(5) {
            currentCoroutineContext().ensureActive()
            require(trustedDownloadUrl(url)) { "Untrusted APK download redirect." }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                requestMethod = "GET"
                instanceFollowRedirects = false
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", "DataCube-AU-Android-Updater")
                if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
            }
            var handedOff = false
            try {
                if (connection.responseCode !in setOf(301, 302, 303, 307, 308)) {
                    handedOff = true
                    return connection
                }
                url = URL(url, connection.getHeaderField("Location")
                    ?: throw IOException("Update redirect has no destination."))
            } finally {
                if (!handedOff) connection.disconnect()
            }
        }
        throw IOException("Too many APK redirects.")
    }

    private fun markVerified(context: Context, release: AndroidUpdateRelease) {
        check(context.getSharedPreferences("datacube_updates", Context.MODE_PRIVATE).edit()
            .putString("verified_apk", "${release.versionCode}:${release.sha256}").commit()) { "Cannot save verified update state." }
    }

    internal fun validResumeRange(header: String?, offset: Long, size: Long): Boolean {
        if (offset <= 0L || offset >= size) return false
        val match = Regex("""bytes (\d+)-(\d+)/(\d+)""").matchEntire(header.orEmpty()) ?: return false
        return match.groupValues[1].toLongOrNull() == offset &&
            match.groupValues[2].toLongOrNull() == size - 1 &&
            match.groupValues[3].toLongOrNull() == size
    }

    internal fun cleanupInstalled(context: Context) {
        File(context.filesDir, "updates").listFiles().orEmpty().forEach { file ->
            val version = Regex("""datacube-(\d+)\.apk(?:\.partial)?""").matchEntire(file.name)
                ?.groupValues?.get(1)?.toIntOrNull()
            if (version != null && version <= installedVersion()) file.delete()
        }
    }

    private suspend fun hashFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val data = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(data)
                if (n < 0) break
                digest.update(data, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Suppress("DEPRECATION")
    private fun verifyPackage(context: Context, apk: File, requestedVersion: Int) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags) ?: error("Downloaded update is not a valid Android package.")
        require(info.packageName == context.packageName) { "Update is for a different app." }
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
            else info.versionCode.toLong()
        require(code == requestedVersion.toLong() && code > BuildConfig.VERSION_CODE) {
            "Update version did not match the published release."
        }
        // Require exactly the currently installed signer set. No rotation is
        // supported by this direct-distribution channel. Android still verifies
        // the cryptographic APK signature at installation.
        val installed = context.packageManager.getPackageInfo(context.packageName, flags)
        @Suppress("DEPRECATION")
        fun certificates(pkg: android.content.pm.PackageInfo): Set<String> {
            val signatures = if (Build.VERSION.SDK_INT >= 28)
                pkg.signingInfo?.apkContentsSigners else pkg.signatures
            return signatures.orEmpty().map { signature ->
                MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            }.toSet()
        }
        val current = certificates(installed)
        val incoming = certificates(info)
        require(current.isNotEmpty() && incoming == current) {
            "Update signer does not match the installed app. Keep your current installation."
        }
    }

    suspend fun launchInstaller(context: Context, release: AndroidUpdateRelease): InstallStatus {
        check(DistributionAdChannel.current().usesDirectUpdater) { "Updates are managed by your distribution channel." }
        val file = updateFile(context, release)
        check(file.isFile && file.length() == release.sizeBytes) {
            "The update has not been downloaded yet."
        }
        withContext(Dispatchers.IO) {
            try {
                require(hashFile(file) == release.sha256) { "Downloaded update failed integrity verification." }
                verifyPackage(context, file, release.versionCode)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                file.delete()
                context.getSharedPreferences("datacube_updates", Context.MODE_PRIVATE).edit().remove("verified_apk").commit()
                throw failure
            }
        }
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            return InstallStatus.PERMISSION_REQUIRED
        }
        val uri = FileProvider.getUriForFile(context,
            context.packageName + ".updates", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return InstallStatus.OPENED_INSTALLER
    }

    fun openInstallPermissionSettings(context: Context) {
        check(DistributionAdChannel.current().usesDirectUpdater) { "Updates are managed by your distribution channel." }
        val uri = Uri.parse("package:" + context.packageName)
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** A one-shot notice when the operating system has replaced the installed APK. */
    fun consumeUpdatedOnLaunch(context: Context): Boolean {
        val preferences = context.getSharedPreferences("datacube_updates", Context.MODE_PRIVATE)
        val previous = preferences.getInt("installed_version", 0)
        val current = BuildConfig.VERSION_CODE
        if (previous != current) preferences.edit().putInt("installed_version", current).apply()
        return previous > 0 && current > previous
    }
}
