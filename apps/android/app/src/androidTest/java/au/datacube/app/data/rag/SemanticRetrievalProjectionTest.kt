package au.datacube.app.data.rag

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import au.datacube.app.data.DataCubeDatabase
import au.datacube.app.data.LocalDocument
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SemanticRetrievalProjectionTest {
    @Test fun scoringAndHydrationKeepDocumentModelAndSourceScopes() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, DataCubeDatabase::class.java).build()
        try {
            for (id in listOf("doc-a", "doc-b"))
                db.documents().insert(LocalDocument(id, "test.txt", "txt", "text/plain", 1L, "", 0L))
            val dao = db.semanticChunks()
            val bytes = DenseVectorCodec.encode(floatArrayOf(1f, 0f))
            fun chunk(doc: String, model: String, hash: String, ordinal: Int, body: String) =
                SemanticVectorChunk(doc, model, ordinal, ordinal + 1, body, hash, 2, bytes)
            dao.insertAll(listOf(
                chunk("doc-a", "active", "revision-a", 0, "first passage"),
                chunk("doc-a", "active", "revision-a", 1, "second passage"),
                chunk("doc-a", "active", "revision-b", 2, "wrong revision"),
                chunk("doc-a", "staging", "revision-a", 3, "unpublished"),
                chunk("doc-b", "active", "revision-a", 4, "other document")
            ))
            val first = dao.scoringPage("doc-a", "active", "revision-a", -1, 1)
            assertEquals(listOf(0), first.map { it.ordinal })
            assertArrayEquals(bytes, first.single().vectorBytes)
            val next = dao.scoringPage("doc-a", "active", "revision-a", 0, 64)
            assertEquals(listOf(1), next.map { it.ordinal })
            val evidence = dao.evidenceForOrdinals("doc-a", "active", "revision-a", listOf(1, 2, 3, 4))
            assertEquals(listOf(SemanticEvidenceRow(1, 2, "second passage")), evidence)
        } finally { db.close() }
    }
}
