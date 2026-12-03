package au.datacube.app.updates

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.*
import au.datacube.app.R
import au.datacube.app.monetization.DistributionAdChannel
import au.datacube.app.notifications.LocalNotificationService
import au.datacube.app.notifications.TaskDestination
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** A single durable, explicitly requested download; no screen owns the transfer. */
internal class AndroidUpdateDownloads(context: Context) {
    private val app = context.applicationContext
    private val work = WorkManager.getInstance(app)
    private val prefs = app.getSharedPreferences("datacube_updates", Context.MODE_PRIVATE)
    fun observe() = work.getWorkInfosForUniqueWorkFlow(WORK_NAME)
    fun selected(): AndroidUpdateRelease? = runCatching {
        if (!DistributionAdChannel.current().usesDirectUpdater) return null
        AndroidUpdateManager.parseManifest(JSONObject(prefs.getString("requested_release", null) ?: return null))
            .takeIf { it.versionCode > AndroidUpdateManager.installedVersion() }
    }.getOrNull()

    suspend fun start(release: AndroidUpdateRelease) = withContext(Dispatchers.IO + NonCancellable) {
        check(DistributionAdChannel.current().usesDirectUpdater) { "Updates are managed by your distribution channel." }
        enqueueLock.withLock {
            val json = encode(release)
            val verified = AndroidUpdateManager.parseManifest(JSONObject(json))
            require(verified.versionCode > AndroidUpdateManager.installedVersion())
            if (work.getWorkInfosForUniqueWork(WORK_NAME).get().any { !it.state.isFinished }) return@withLock
            check(prefs.edit().putString("requested_release", json).commit()) { "Cannot save update request." }
            val request = OneTimeWorkRequestBuilder<AndroidUpdateDownloadWorker>()
                .setInputData(workDataOf(KEY_RELEASE to json))
                .addTag(releaseTag(release.versionCode))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .build()
            work.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request).result.get()
            Unit
        }
    }

    suspend fun cancel() = withContext(Dispatchers.IO + NonCancellable) {
        enqueueLock.withLock { work.cancelUniqueWork(WORK_NAME).result.get(); Unit }
    }

    companion object {
        private val enqueueLock = Mutex()
        const val WORK_NAME = "datacube-android-update-download"
        fun releaseTag(version: Int) = "apk-release-$version"
        const val KEY_RELEASE = "release"
        const val KEY_PERCENT = "percent"
        const val KEY_ERROR = "error"
        fun encode(r: AndroidUpdateRelease) = JSONObject().put("schema", 1)
            .put("versionCode", r.versionCode).put("versionName", r.versionName)
            .put("apkUrl", r.apkUrl).put("sizeBytes", r.sizeBytes)
            .put("sha256", r.sha256).put("notes", r.notes).toString()
    }
}

class AndroidUpdateDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = applicationContext
    private fun foreground(version: Int, percent: Int): ForegroundInfo {
        app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel("au_apk_download", "App update downloads", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(app, "au_apk_download")
            .setSmallIcon(R.drawable.ic_notification_datacube)
            .setContentTitle("DataCube AU · App update")
            .setContentText(if (percent >= 100) "Verifying APK" else if (percent < 0) "Preparing download" else "Downloading update · $percent%")
            .setContentIntent(TaskDestination.pending(app, TaskDestination.UPDATES, "apk-$version"))
            .setProgress(100, percent.coerceAtLeast(0), percent < 0 || percent >= 100)
            .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(76002, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(76002, notification)
    }

    override suspend fun doWork(): Result {
        if (!DistributionAdChannel.current().usesDirectUpdater) return Result.success()
        val release = try {
            AndroidUpdateManager.parseManifest(JSONObject(inputData.getString(AndroidUpdateDownloads.KEY_RELEASE).orEmpty()))
        } catch (_: Exception) { return Result.failure() }
        if (release.versionCode <= AndroidUpdateManager.installedVersion()) {
            withContext(Dispatchers.IO) { AndroidUpdateManager.cleanupInstalled(app) }
            return Result.success()
        }
        val notices = LocalNotificationService(app)
        var promoted = false
        try {
            // Some Android background-start restrictions disallow promotion; the
            // durable worker still resumes if stopped by the operating system.
            try { setForeground(foreground(release.versionCode, -1)); promoted = true }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
            AndroidUpdateManager.download(app, release) { percent ->
                setProgress(workDataOf(AndroidUpdateDownloads.KEY_PERCENT to percent))
                if (promoted) {
                    try { setForeground(foreground(release.versionCode, percent)) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { promoted = false }
                }
                if (!promoted) notices.showUpdateDownloadProgress(release.versionCode, percent)
            }
            runCatching { notices.showAiReady("apk-${release.versionCode}", "Update downloaded · open App updates to install.", TaskDestination.UPDATES) }
            return Result.success(workDataOf(AndroidUpdateDownloads.KEY_PERCENT to 100))
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (network: IOException) {
            if (runAttemptCount < 3) return Result.retry()
            val message = "Update connection failed after several attempts. Saved bytes can be resumed; try another connection or the official download page."
            runCatching { notices.showAiReady("apk-${release.versionCode}", message, TaskDestination.UPDATES) }
            return Result.failure(workDataOf(AndroidUpdateDownloads.KEY_ERROR to message))
        } catch (failure: Exception) {
            val message = (failure.message ?: "Update download failed.").take(300)
            runCatching { notices.showAiReady("apk-${release.versionCode}", "Update needs attention. Open App updates.", TaskDestination.UPDATES) }
            return Result.failure(workDataOf(AndroidUpdateDownloads.KEY_ERROR to message))
        } finally { notices.clearUpdateDownloadProgress(release.versionCode) }
    }
}
