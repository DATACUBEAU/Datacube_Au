package au.datacube.app.ui.documents

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import au.datacube.app.data.ExtractedTextStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersistentStudyNotesTest {
    @Test fun persistedNotesAreBoundToTheExactSource() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val id = UUID.randomUUID().toString()
        val source = ExtractedTextStore.fileFor(context.filesDir,id)
        try {
            source.parentFile?.mkdirs()
            source.writeText("Motion is a change in position.")
            val hash = requireNotNull(PersistentStudyNotes.sourceHash(context.filesDir,id))
            PersistentStudyNotes.save(context.filesDir,id,hash,"TOPIC: Motion\nMotion changes position [1].",
                listOf(SourceSnippet("Motion is a change in position.",1)))
            val restored = requireNotNull(PersistentStudyNotes.load(context.filesDir,id))
            assertTrue(restored.text.contains("Motion"))
            assertEquals(1,restored.sources.single().page)
            source.writeText("A different source.")
            assertNull(PersistentStudyNotes.load(context.filesDir,id))
        } finally {
            PersistentStudyNotes.delete(context.filesDir,id)
            source.delete()
        }
    }

    @Test fun notebookSurvivesInterruptionAndInvalidatesOnSourceChange() = runBlocking {
        val root = ApplicationProvider.getApplicationContext<Context>().filesDir
        val id = UUID.randomUUID().toString()
        val source = ExtractedTextStore.fileFor(root, id)
        try {
            source.parentFile?.mkdirs()
            source.writeText("Study the distinction between velocity and acceleration.")
            val hash = requireNotNull(PersistentStudyNotes.sourceHash(root, id))
            val chapter = NoteChapter("TOPIC: Velocity\n" + "Change in position. ".repeat(250), listOf(1))
            val draft = SmartNotebook(NoteDepth.COMPREHENSIVE, "motion", "model", true,
                4, listOf(chapter, chapter, chapter), false)
            PersistentStudyNotes.saveBook(root, id, hash, draft)
            assertEquals(draft, PersistentStudyNotes.loadBook(root, id, hash))
            val finished = draft.copy(chapters = draft.chapters + chapter)
            PersistentStudyNotes.saveBook(root, id, hash, finished)
            assertEquals(finished, PersistentStudyNotes.loadBook(root, id, hash))
            source.writeText("Changed text.")
            val changed = requireNotNull(PersistentStudyNotes.sourceHash(root, id))
            assertNull(PersistentStudyNotes.loadBook(root, id, changed))
            assertTrue(runCatching { PersistentStudyNotes.saveBook(root, id, hash, draft) }.isFailure)
            PersistentStudyNotes.delete(root, id)
            assertNull(PersistentStudyNotes.loadBook(root, id, hash))
        } finally {
            PersistentStudyNotes.delete(root, id)
            source.delete()
        }
    }
}
