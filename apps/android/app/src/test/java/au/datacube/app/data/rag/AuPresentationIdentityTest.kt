package au.datacube.app.data.rag

import org.junit.Assert.*
import org.junit.Test

class AuPresentationIdentityTest {
    @Test fun checkpointIdentityIncludesSourceScopeAccountModelAndContracts() {
        val identity = AuPresentationCheckpoint.Identity("owner", "document", "a".repeat(64),
            "whole document", "qwen3-1.7b", "b".repeat(64), "auto", "Create a presentation")
        val changed = listOf(
            identity.copy(accountId = "other"),
            identity.copy(documentId = "other"),
            identity.copy(sourceHash = "c".repeat(64)),
            identity.copy(scope = "chapter 3"),
            identity.copy(modelId = "another"),
            identity.copy(modelVersion = "d".repeat(64)),
            identity.copy(visualSetting = "tree"),
            identity.copy(request = "Teach this chapter visually"),
            identity.copy(plannerVersion = identity.plannerVersion + 1),
            identity.copy(contractVersion = identity.contractVersion + 1)
        )
        assertEquals(identity.key, identity.copy().key)
        assertEquals(changed.size + 1, (changed.map { it.key } + identity.key).toSet().size)
    }
}
