package au.datacube.app.notifications
import org.junit.Assert.*
import org.junit.Test

class TaskDestinationTest {
    @Test fun updateNotificationsOpenSpecificUpdateDestination() {
        assertEquals("app-updates", TaskDestination.forCompletion("apk-123"))
        assertEquals("app-updates", TaskDestination.validated(TaskDestination.UPDATES))
        assertEquals("document/sample?tab=4", TaskDestination.forCompletion("sample-podcast"))
        assertNull(TaskDestination.validated("app-updates/other"))
        assertNull(TaskDestination.validated("https://example.com"))
    }
}
