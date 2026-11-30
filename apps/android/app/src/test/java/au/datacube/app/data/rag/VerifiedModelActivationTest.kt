package au.datacube.app.data.rag

import org.junit.Assert.*
import org.junit.Test

class VerifiedModelActivationTest {
    private val original = VerifiedModelActivation.Identity(
        "/private/models/model.litertlm", 1L, 42L, 1024L, 123456L, 100L, "a".repeat(64)
    )

    @Test fun unchangedPrivateFileCanReuseSuccessfulReceipt() {
        val cache = VerifiedModelActivation.Receipts()
        assertFalse(cache.contains(original))
        cache.remember(original)
        assertTrue(cache.contains(original.copy()))
        assertFalse(cache.contains(null))
    }

    @Test fun modelReplacementOrPublisherChangeInvalidatesReceipt() {
        val cache = VerifiedModelActivation.Receipts()
        cache.remember(original)
        for (changed in listOf(original.copy(inode = 43L), original.copy(device = 2L),
            original.copy(bytes = 2048L), original.copy(modifiedMs = 123457L),
            original.copy(changedSeconds = 101L), original.copy(publisherSha256 = "b".repeat(64)))) {
            assertFalse(cache.contains(changed))
        }
        cache.clear()
        assertFalse(cache.contains(original))
    }
}
