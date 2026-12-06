package au.datacube.app.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import au.datacube.app.MainActivity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import au.datacube.app.R
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import android.content.pm.ServiceInfo
import kotlinx.coroutines.CancellationException

/**
 * One persistent, low-priority status notification per document. These
 * notifications describe REAL worker progress, never simulated AI thinking.
 * They are private on lock screens and never contain document titles/text.
 */
class LocalNotificationService(private val context: Context) {
    fun enabled(): Boolean = manager() != null

    fun ensureChannels() {
        val service = context.getSystemService(NotificationManager::class.java) ?: return
        service.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Background processing", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Document extraction and indexing progress"
            setShowBadge(false)
        })
        service.createNotificationChannel(NotificationChannel(READY_CHANNEL, "AU task completion", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Completed document, AI and audio tasks"
        })
    }

    fun showPermissionExample() {
        showAiReady("notifications-enabled", "Notifications are enabled. AU will keep you informed about your tasks.")
    }

    private fun manager(): NotificationManager? {
        val service = context.getSystemService(NotificationManager::class.java) ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
        ) return null
        if (!service.areNotificationsEnabled()) return null
        ensureChannels()
        return service
    }

    private fun workerNotification(detail: String, percent: Int?, documentId: String? = null): Notification {
        ensureChannels()
        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_datacube)
            .setContentTitle("DataCube AU · Preparing document")
            .setContentText(detail).setContentIntent(TaskDestination.pending(context,
                documentId?.let { TaskDestination.document(it) } ?: "documents", documentId.orEmpty()))
            .setProgress(100, percent?.coerceIn(0, 100) ?: 0, percent == null)
            .setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_PROGRESS).build()
    }

    private fun workerId(worker: CoroutineWorker): Int = 0x20000000 or (worker.id.hashCode() and 0x0fffffff)

    /** WorkManager owns foreground-service lifetime; background-start restrictions
     * may deny promotion, in which case the durable worker still runs normally. */
    suspend fun startDocumentWorker(worker: CoroutineWorker, detail: String, percent: Int? = null, documentId: String? = null): Boolean {
        val notification = workerNotification(detail, percent, documentId)
        return try {
            val info = if (Build.VERSION.SDK_INT >= 29)
                ForegroundInfo(workerId(worker), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else ForegroundInfo(workerId(worker), notification)
            worker.setForeground(info)
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
    }

    fun updateDocumentWorker(worker: CoroutineWorker, documentId: String, foreground: Boolean,
        detail: String, percent: Int? = null) {
        val manager = manager() ?: return
        val notice = workerNotification(detail, percent, documentId)
        runCatching {
            if (foreground) manager.notify(workerId(worker), notice)
            else manager.notify(tag(documentId), PROGRESS_ID, notice)
        }
    }

    fun showDocumentExtraction(documentId: String, percentage: Int) {
        val progress = percentage.coerceIn(0, 95)
        postProgress(documentId, progress, "Extracting document text · $progress%")
    }

    fun showDocumentSearchIndexing(documentId: String, indexedPassages: Int) {
        val service = manager() ?: return
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_datacube)
            .setContentTitle("Preparing document search")
            .setContentText("Indexed " + indexedPassages.coerceAtLeast(0) + " passages")
            .setContentIntent(TaskDestination.pending(context, TaskDestination.document(documentId), documentId))
            .setProgress(0, 0, true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()
        service.notify(tag(documentId), PROGRESS_ID, notification)
    }

    fun showDocumentIndexing(documentId: String, indexedChunks: Int, totalChunks: Int) {
        if (totalChunks <= 0) return
        val done = indexedChunks.coerceIn(0, totalChunks)
        val progress = (done * 100L / totalChunks).toInt()
        postProgress(documentId, progress, "Indexing $done of $totalChunks text chunks")
    }

    private fun postProgress(documentId: String, percent: Int, detail: String) {
        val manager = manager() ?: return
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_datacube)
            .setContentTitle("Preparing document")
            .setContentText(detail)
            .setContentIntent(TaskDestination.pending(context, TaskDestination.document(documentId), documentId))
            .setProgress(100, percent, false)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()
        manager.notify(tag(documentId), PROGRESS_ID, notification)
    }

    fun clearDocumentProgress(documentId: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(tag(documentId), PROGRESS_ID)
    }

    fun showDocumentCheckComplete(jobId: String, documentId: String) {
        // Integrity verification runs independently from extraction. Do not clear its progress.
    }

    fun showTextReady(documentId: String) {
        clearDocumentProgress(documentId)
        // Text is available, but indexing may still be running. Final alert comes from the index worker.
    }

    fun showIndexComplete(documentId: String) {
        clearDocumentProgress(documentId)
        showCompletion(documentId, "Document search index is ready")
    }

    private fun showCompletion(documentId: String, message: String) {
        val manager = manager() ?: return
        val notification = Notification.Builder(context, READY_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_datacube)
            .setContentIntent(TaskDestination.pending(context, TaskDestination.document(documentId), documentId))
            .setContentTitle("DataCube AU")
            .setContentText(message)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()
        runCatching { manager.notify(tag(documentId), COMPLETE_ID, notification) }
    }

    fun showSemanticComplete(documentId: String) {
        showCompletion(documentId, "Document semantic search is ready")
    }

    fun showSemanticFailed(documentId: String) {
        val manager = manager() ?: return
        manager.createNotificationChannel(NotificationChannel("au_semantic_attention", "Optional search notices", NotificationManager.IMPORTANCE_LOW))
        runCatching { manager.notify(tag(documentId), COMPLETE_ID, Notification.Builder(context, "au_semantic_attention")
            .setSmallIcon(R.drawable.ic_notification_datacube).setContentTitle("Document search")
            .setContentText("Semantic search unavailable. Keyword search still works.")
            .setContentIntent(TaskDestination.pending(context, TaskDestination.document(documentId), documentId))
            .setOnlyAlertOnce(true).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()) }
    }

    fun showDocumentFailed(documentId: String) {
        clearDocumentProgress(documentId)
        showCompletion(documentId, "Document processing needs attention. Open AU to review.")
    }

    /** Update progress reflects transferred bytes; never imply verification before it finishes. */
    fun showUpdateDownloadProgress(versionCode: Int, percent: Int) {
        val manager = manager() ?: return
        val progress = percent.coerceIn(0, 100)
        runCatching {
            manager.notify("au-update-download-$versionCode", PROGRESS_ID, Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_datacube)
                .setContentTitle("DataCube AU · App update")
                .setContentText(if (progress == 100) "Verifying downloaded APK" else "Downloading update · $progress%")
                .setContentIntent(TaskDestination.pending(context, TaskDestination.UPDATES, "apk-$versionCode"))
                .setProgress(100, progress, progress == 100)
                .setOnlyAlertOnce(true).setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).build())
        }
    }

    fun clearUpdateDownloadProgress(versionCode: Int) {
        context.getSystemService(NotificationManager::class.java)?.cancel("au-update-download-$versionCode", PROGRESS_ID)
    }

    /** Completion alerts are separate from silent ongoing progress. No private text. */
    fun showAiReady(key: String, message: String, destination: String? = TaskDestination.forCompletion(key)) {
        val manager = manager() ?: return
        manager.createNotificationChannel(NotificationChannel(
            "au_ai_ready", "AI and audio ready", NotificationManager.IMPORTANCE_HIGH
        ))
        val open = TaskDestination.pending(context, destination, key)
        runCatching { manager.notify("au-ready-$key", 1, Notification.Builder(context, "au_ai_ready")
            .setSmallIcon(R.drawable.ic_notification_datacube)
            .setContentTitle("DataCube AU").setContentText(message)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open).setOnlyAlertOnce(true).setAutoCancel(true).build()) }
    }

    /** Only completed, visible answer prose is shown; no reasoning, source
     * excerpts or model commands. Lock-screen public version is generic.
     * Missing account-scoped navigation deliberately suppresses the preview.
     */
    fun showChatResponse(key: String, answer: String, destination: String) {
        if (!destination.startsWith("chat-task/") || TaskDestination.validated(destination) == null) {
            showAiReady(key, "AU response is ready", destination)
            return
        }
        val manager = manager() ?: return
        manager.createNotificationChannel(NotificationChannel("au_ai_ready", "AI and audio ready", NotificationManager.IMPORTANCE_HIGH))
        val open = TaskDestination.pending(context, destination, key)
        val generic = "AU response is ready"
        val preview = ChatNotificationPreview.fromAnswer(answer) ?: generic
        val publicNotice = Notification.Builder(context, "au_ai_ready")
            .setSmallIcon(R.drawable.ic_notification_datacube)
            .setContentTitle("DataCube AU").setContentText(generic)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(open)
            .setAutoCancel(true).build()
        runCatching {
            manager.notify("au-ready-$key", 1, Notification.Builder(context, "au_ai_ready")
                .setSmallIcon(R.drawable.ic_notification_datacube)
                .setContentTitle("AU responded").setContentText(preview)
                .setStyle(Notification.BigTextStyle().bigText(preview))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(publicNotice)
                .setContentIntent(open).setOnlyAlertOnce(true).setAutoCancel(true).build())
        }
    }

    fun clearChatResponses() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.activeNotifications.filter { it.tag?.startsWith("au-ready-chat-answer-") == true }
                .forEach { manager.cancel(it.tag, it.id) }
        }
    }

    fun cancelDocument(documentId: String, legacyJobIds: Collection<String>) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(tag(documentId), COMPLETE_ID)
        manager.cancel(tag(documentId), PROGRESS_ID)
        // Study completion alerts use the AI-ready namespace, not the
        // document progress tag. Cancel only this document's exact keys.
        TaskDestination.documentCompletionKeys(documentId).forEach { key ->
            manager.cancel("au-ready-$key", 1)
        }
        // Previous app versions used integer job hashes for completion alerts.
        legacyJobIds.forEach { id -> manager.cancel(id.hashCode() and Int.MAX_VALUE) }
    }

    companion object {
        private const val CHANNEL_ID = "datacube_local_processing"
        private const val READY_CHANNEL = "au_document_ready_v2"
        private const val COMPLETE_ID = 1
        private const val PROGRESS_ID = 2
        private fun tag(documentId: String) = "document-$documentId"
    }
}
