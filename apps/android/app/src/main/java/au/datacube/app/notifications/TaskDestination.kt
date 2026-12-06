package au.datacube.app.notifications

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import au.datacube.app.MainActivity

/** Explicit, immutable notification taps, restricted to authenticated local navigation. */
object TaskDestination {
    private const val ACTION = "au.datacube.app.OPEN_TASK"
    private const val EXTRA = "au_task_route"
    private val id = Regex("[A-Za-z0-9_-]{1,80}")
    private val documentRoute = Regex("document/[A-Za-z0-9_-]{1,80}[?]tab=[0-4]")
    private val collectionRoute = Regex("collection-chat/[A-Za-z0-9_-]{1,80}")
    fun document(documentId: String, tab: Int = 0): String =
        if (documentId.matches(id)) "document/$documentId?tab=${tab.coerceIn(0,4)}" else "documents"
    fun gist(collectionId: String? = null): String =
        if (collectionId != null && collectionId.matches(id)) "collection-chat/$collectionId" else "discs"
    // The account binding is removed before passing the route to NavController.
    private val chatTask = Regex("chat-task/([A-Za-z0-9_-]{8,64})/(global|collection|document)/([A-Za-z0-9_-]{1,80})/([A-Za-z0-9_-]{1,80})/([A-Za-z0-9_-]{1,80})")
    fun chat(accountId: String?, threadId: String, collectionId: String? = null, documentId: String? = null): String {
        val fallback = documentId?.let { document(it) } ?: gist(collectionId)
        if (accountId == null || !accountId.matches(Regex("[A-Za-z0-9_-]{8,64}")) ||
            !threadId.matches(id) || (collectionId != null && !collectionId.matches(id)) ||
            (documentId != null && !documentId.matches(id))) return fallback
        val type = if (documentId != null) "document" else if (collectionId != null) "collection" else "global"
        return "chat-task/$accountId/$type/${documentId ?: collectionId ?: "none"}/${collectionId ?: "none"}/$threadId"
    }
    fun navigationRoute(route: String?, accountId: String): String? {
        val safe = validated(route) ?: return null
        val task = chatTask.matchEntire(safe) ?: return safe
        val (account, type, workspace, collection, thread) = task.destructured
        if (account != accountId) return null
        return when (type) {
            "global" -> "discs?thread=$thread"
            "collection" -> "collection-chat/$workspace?thread=$thread"
            "document" -> document(workspace) + (if (collection != "none") "&collection=$collection" else "") + "&thread=$thread"
            else -> null
        }
    }
    const val UPDATES = "app-updates"
    fun validated(route: String?): String? = route?.takeIf {
        it in setOf("home", "documents", "discs", "models", "model-vault", "settings", UPDATES) ||
            documentRoute.matches(it) || collectionRoute.matches(it) || chatTask.matches(it)
    }
    fun fromIntent(intent: Intent?): String? =
        if (intent?.action == ACTION) validated(intent.getStringExtra(EXTRA)) else null
    fun pending(context: Context, route: String?, key: String = ""): PendingIntent {
        val target = validated(route) ?: "home"
        val intent = Intent(context, MainActivity::class.java).setAction(ACTION)
            .setData(Uri.Builder().scheme("datacube-task").authority("local").appendPath(target).appendPath(key.take(180)).build())
            .putExtra(EXTRA, target)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    /** Exact completion keys owned by this document, not prefix matches. */
    internal fun documentCompletionKeys(documentId: String): List<String> =
        if (documentId.matches(id)) listOf("NOTES", "REVISION", "PRACTICE", "podcast")
            .map { "$documentId-$it" } else emptyList()

    fun forCompletion(key: String): String? = when {
        key.startsWith("model-") -> "models"
        key.startsWith("apk-") -> UPDATES
        key.endsWith("-NOTES") -> document(key.removeSuffix("-NOTES"), 1)
        key.endsWith("-REVISION") -> document(key.removeSuffix("-REVISION"), 2)
        key.endsWith("-PRACTICE") -> document(key.removeSuffix("-PRACTICE"), 3)
        key.endsWith("-podcast") -> document(key.removeSuffix("-podcast"), 4)
        else -> null
    }
}
