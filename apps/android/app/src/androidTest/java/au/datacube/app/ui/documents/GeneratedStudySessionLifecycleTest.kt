package au.datacube.app.ui.documents

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GeneratedStudySessionLifecycleTest {
    @Test fun documentRemovalDisposesEveryModeAndRejectsStaleUiActions() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val id = UUID.randomUUID().toString()
        val otherId = UUID.randomUUID().toString()
        withContext(Dispatchers.Main) {
            try {
                val notes = GeneratedStudySessions.get(id,GeneratedStudyMode.NOTES)
                val practice = GeneratedStudySessions.get(id,GeneratedStudyMode.PRACTICE)
                val other = GeneratedStudySessions.get(otherId,GeneratedStudyMode.NOTES)
                notes.restoreNotes(context,id)
                practice.attach(context,Uri.parse("fixture://unused"))
                assertTrue(notes.restoring)
                assertTrue(practice.attaching)
                GeneratedStudySessions.clear(id)
                assertFalse(notes.restoring)
                assertFalse(practice.attaching)
                assertNull(practice.attachmentText)
                assertEquals("",notes.response)
                notes.restoreNotes(context,id)
                practice.attach(context,Uri.parse("fixture://unused"))
                assertFalse(notes.restoring)
                assertFalse(practice.attaching)
                assertNotSame(notes,GeneratedStudySessions.get(id,GeneratedStudyMode.NOTES))
                assertNotSame(practice,GeneratedStudySessions.get(id,GeneratedStudyMode.PRACTICE))
                assertSame(other,GeneratedStudySessions.get(otherId,GeneratedStudyMode.NOTES))
            } finally {
                GeneratedStudySessions.clear(id)
                GeneratedStudySessions.clear(otherId)
            }
        }
    }

    @Test fun disposedSessionCannotPublishStudyNotifications() = runBlocking {
        val id = UUID.randomUUID().toString()
        withContext(Dispatchers.Main) {
            try {
                val session = GeneratedStudySessions.get(id, GeneratedStudyMode.NOTES)
                var published = 0
                session.publishIfActive { published++ }
                assertEquals(1, published)
                GeneratedStudySessions.clear(id)
                session.publishIfActive { published++ }
                assertEquals(1, published)
                val replacement = GeneratedStudySessions.get(id, GeneratedStudyMode.NOTES)
                replacement.publishIfActive { published++ }
                assertEquals(2, published)
                session.publishIfActive { published++ }
                assertEquals(2, published)
            } finally { GeneratedStudySessions.clear(id) }
        }
    }

    @Test fun releasingAllSessionsDoesNotReuseDisposedState() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val id = UUID.randomUUID().toString()
        withContext(Dispatchers.Main) {
            try {
                val session = GeneratedStudySessions.get(id,GeneratedStudyMode.REVISION)
                session.attach(context,Uri.parse("fixture://unused"))
                GeneratedStudySessions.releaseAll()
                assertFalse(session.attaching)
                assertFalse(session.working)
                assertNull(session.attachmentLabel)
                assertNull(session.error)
                session.attach(context,Uri.parse("fixture://unused"))
                assertFalse(session.attaching)
                assertNotSame(session,GeneratedStudySessions.get(id,GeneratedStudyMode.REVISION))
            } finally { GeneratedStudySessions.clear(id) }
        }
    }
}
