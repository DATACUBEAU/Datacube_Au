package au.datacube.app.notifications
import au.datacube.app.ui.documents.GeneratedStudyMode
import au.datacube.app.ui.documents.destination
import org.junit.Assert.*
import org.junit.Test

class TaskDestinationTest {
    @Test fun exactThreadRoutingIsAccountBoundAndCollectionAware() {
        val account = "account-123"
        val thread = "thread-456"
        val global = TaskDestination.chat(account,thread)
        assertEquals("discs?thread=thread-456",TaskDestination.navigationRoute(global,account))
        assertNull(TaskDestination.navigationRoute(global,"different-account"))
        val collection = TaskDestination.chat(account,thread,"collection-id")
        assertEquals("collection-chat/collection-id?thread=thread-456",TaskDestination.navigationRoute(collection,account))
        val document = TaskDestination.chat(account,thread,"collection-id","document-id")
        assertEquals("document/document-id?tab=0&collection=collection-id&thread=thread-456",TaskDestination.navigationRoute(document,account))
        assertEquals("document/document-id?tab=0&thread=thread-456",TaskDestination.navigationRoute(TaskDestination.chat(account,thread,documentId="document-id"),account))
        assertNull(TaskDestination.validated("chat-task/account-123/global/none/none/../other"))
        assertEquals("app-updates",TaskDestination.navigationRoute(TaskDestination.UPDATES,account))
    }

    @Test fun documentCleanupTargetsOnlyExactStudyNotifications() {
        val keys = TaskDestination.documentCompletionKeys("sample")
        assertEquals(listOf("sample-NOTES", "sample-REVISION", "sample-PRACTICE", "sample-podcast"), keys)
        assertEquals(listOf(1, 2, 3, 4).map { "document/sample?tab=$it" },
            keys.map { TaskDestination.forCompletion(it) })
        assertTrue(keys.intersect(TaskDestination.documentCompletionKeys("sample-other").toSet()).isEmpty())
        assertTrue(TaskDestination.documentCompletionKeys("../other").isEmpty())
        assertTrue(TaskDestination.documentCompletionKeys("").isEmpty())
    }

    @Test fun explicitStudyDestinationsDoNotDependOnNotificationKeyPrefixes() {
        for (id in listOf("sample", "model-example", "apk-example")) {
            assertEquals("document/$id?tab=1", GeneratedStudyMode.NOTES.destination(id))
            assertEquals("document/$id?tab=2", GeneratedStudyMode.REVISION.destination(id))
            assertEquals("document/$id?tab=3", GeneratedStudyMode.PRACTICE.destination(id))
            assertEquals("document/$id?tab=4", TaskDestination.document(id, 4))
        }
        assertEquals("documents", GeneratedStudyMode.NOTES.destination("../other"))
    }

    @Test fun updateNotificationsOpenSpecificUpdateDestination() {
        assertEquals("app-updates", TaskDestination.forCompletion("apk-123"))
        assertEquals("app-updates", TaskDestination.validated(TaskDestination.UPDATES))
        assertEquals("document/sample?tab=4", TaskDestination.forCompletion("sample-podcast"))
        assertNull(TaskDestination.validated("app-updates/other"))
        assertNull(TaskDestination.validated("https://example.com"))
    }
}
