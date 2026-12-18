package au.datacube.app.data.rag

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AuPresentationCheckpointTest {
    @Test fun committedPrefixRestoresAndChangedIdentityDoesNotReuseIt() = runBlocking {
        val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "presentation-checkpoint-${UUID.randomUUID()}")
        val plan = AuPresentationPlanner.plan("First evidence.\n\nSecond evidence.")
        val identity = AuPresentationCheckpoint.Identity("owner", "document", "a".repeat(64),
            "Whole document", "model", "b".repeat(64), "auto", "Create a presentation")
        val result = AuPresentationRuntime.validate(plan.sections.first(), "A readable explanation.")
        try {
            AuPresentationCheckpoint.exclusive(root, identity.documentId) {
                AuPresentationCheckpoint.save(root, identity, plan, listOf(result))
                assertEquals(listOf(result), AuPresentationCheckpoint.load(root, identity, plan))
                for (changed in listOf(identity.copy(accountId = "different"),
                    identity.copy(sourceHash = "c".repeat(64)), identity.copy(modelVersion = "d".repeat(64)))) {
                    assertTrue(AuPresentationCheckpoint.load(root, changed, plan).isEmpty())
                }
                assertTrue(AuPresentationCheckpoint.load(root, identity,
                    AuPresentationPlanner.plan("Changed evidence.")).isEmpty())
            }
            val checkpoint = File(root, "study-presentations/document/${identity.key}.json")
            assertTrue(checkpoint.isFile)
            checkpoint.writeText("{broken")
            assertTrue(AuPresentationCheckpoint.load(root, identity, plan).isEmpty())
            val scoped = AuPresentationCheckpoint.scopedDigestRoot(root, identity)
            assertTrue(scoped.mkdirs())
            File(scoped, "source.txt").writeText("interrupted scoped input")
            assertNotEquals(scoped, AuPresentationCheckpoint.scopedDigestRoot(root, identity.copy(accountId = "different")))
            assertNotEquals(scoped, AuPresentationCheckpoint.scopedDigestRoot(root, identity.copy(sourceHash = "c".repeat(64))))
            assertNotEquals(scoped, AuPresentationCheckpoint.scopedDigestRoot(root, identity.copy(modelVersion = "d".repeat(64))))
            AuPresentationCheckpoint.deleteDocument(root, identity.documentId)
            assertFalse(checkpoint.exists())
            assertFalse(scoped.exists())
        } finally { root.deleteRecursively() }
    }
}
