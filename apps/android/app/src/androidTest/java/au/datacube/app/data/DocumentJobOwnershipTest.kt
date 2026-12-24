package au.datacube.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DocumentJobOwnershipTest {
    @Test fun deleteOnlyJobsForTheExactDocumentId() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, DataCubeDatabase::class.java).build()
        val root = File(context.cacheDir, UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val repository = LocalDocumentRepository(db, root)
            val target = "doc_a"
            val file = File(root, "source.txt").apply { writeText("text") }
            db.documents().insert(LocalDocument(target, "source.txt", "txt", "text/plain", 4L, file.path, 0L))
            val records = mapOf(
                "actual" to """{"documentId":"doc_a"}""",
                "legacy" to """{ "documentId" : "doc_a" }""",
                "wildcard" to """{"documentId":"docXa"}""",
                "prefix" to """{"documentId":"doc_a2"}""",
                "case" to """{"documentId":"DOC_A"}""",
                "other" to """{"documentId":"another","title":"doc_a"}"""
            )
            records.forEach { (key, payload) ->
                db.jobs().insert(LocalJob(key, LocalJobKind.DOCUMENT_INTEGRITY_CHECK,
                    LocalJobStatus.QUEUED, payload, 0.0, 0, 0L, 0L))
            }
            val owned = setOf("actual", "legacy")
            assertEquals(owned, repository.jobsForDocument(target).map { it.id }.toSet())
            repository.delete(target)
            assertNull(db.documents().find(target))
            assertFalse(file.exists())
            assertEquals(records.keys - owned, db.jobs().findRecoverable().map { it.id }.toSet())
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
