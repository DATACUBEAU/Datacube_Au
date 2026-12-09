package au.datacube.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import au.datacube.app.data.LocalDocument
import au.datacube.app.ui.documents.QuickReviewStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QuickReviewStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun firstCardCanBeSavedAndNewPagesAppendWithoutLosingProgress() = runBlocking {
        val root = folder.root
        val original = File(root, "lecture.pdf").apply { writeText("immutable source") }
        val doc = LocalDocument("review-doc", "Lecture.pdf", "pdf", "application/pdf",
            original.length(), original.absolutePath, 1L, "a".repeat(64))
        val early = "----- Page 2 -----\nWhat is DNA?"
        val initial = requireNotNull(QuickReviewStore.open(root, "account-a", doc, early))
        assertEquals(1, initial.cards.size)
        val progressed = QuickReviewStore.save(root, "account-a", doc, initial.copy(index = 1, reviewed = 1))
        val reopened = requireNotNull(QuickReviewStore.open(root, "account-a", doc, null))
        assertEquals(progressed, reopened)
        val expanded = requireNotNull(QuickReviewStore.open(root, "account-a", doc,
            early + "\n----- Page 3 -----\nExplain cellular respiration."))
        assertEquals(2, expanded.cards.size)
        assertEquals(initial.cards.first(), expanded.cards.first())
        assertEquals(1, expanded.index)
        assertEquals(1, expanded.reviewed)
        val staleSave = QuickReviewStore.save(root, "account-a", doc, progressed)
        assertEquals(2, staleSave.cards.size)
        assertNull(QuickReviewStore.open(root, "account-b", doc, null))
        QuickReviewStore.delete(root, doc.id)
        assertNull(QuickReviewStore.open(root, "account-a", doc, null))
    }
}
