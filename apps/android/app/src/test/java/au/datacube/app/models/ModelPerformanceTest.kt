package au.datacube.app.models

import org.junit.Assert.*
import org.junit.Test

class ModelPerformanceTest {
    private val light = ModelCatalog.find("qwen3-0.6b-litert")
    private val large = ModelCatalog.find("gemma-4-e4b")
    @Test fun memoryPressureAndArchitecturePreventOptimisticRatings() {
        val device = DeviceCapability(4, 8, "arm64-v8a", "", 1800, 8)
        assertTrue(ModelPerformance.fit(light, device, false).percent > ModelPerformance.fit(large, device, false).percent)
        assertEquals(0, ModelPerformance.fit(light, device.copy(architecture="armeabi-v7a"), false).percent)
        assertTrue(ModelPerformance.fit(light, device.copy(lowMemory=true), false).percent < 30)
        assertTrue(ModelPerformance.fit(light, device.copy(freeStorageGb=0), false).percent < 30)
    }
    @Test fun experimentalArtifactIsPinnedAndNotAutoRecommended() {
        val artifact = requireNotNull(VerifiedModelDownloads.find("smollm2-360m"))
        assertEquals("8e2834da211b439751af968ed650febdde5a8cb8d88bc6c1a3059f049caa5c2e", artifact.sha256)
        assertTrue(artifact.url.contains("/resolve/507c99cfe6541ba2bcd84818786f7b025935e5e1/"))
        assertTrue(VerifiedModelDownloads.isExperimental(artifact.modelId))
        assertEquals("qwen3-0.6b-litert", ModelRecommendations.bestChatModel(3, 4))
    }
    @Test fun mediumModelsUsePublisherPinnedMetadataAndRemainOptIn() {
        val q25 = requireNotNull(VerifiedModelDownloads.find("qwen2.5-1.5b"))
        assertEquals("c4a9b7289365ab80fe599b844b77ad253eb3c53fb0e5d963d699146a6f01255e", q25.sha256)
        assertTrue(q25.url.contains("/resolve/5e6e7a58d03777898b31330a15d2e0a5a9107de3/"))
        val q3 = requireNotNull(VerifiedModelDownloads.find("qwen3-1.7b"))
        assertEquals("2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8", q3.sha256)
        assertTrue(q3.url.contains("/resolve/87603f0ff3fe74b9b77ed0477edb773b4b596f32/"))
        assertTrue(q3.maximumBytes < q25.maximumBytes)
        for (model in listOf(q25, q3)) assertTrue(VerifiedModelDownloads.isExperimental(model.modelId))
        assertEquals("qwen3-0.6b-litert", ModelRecommendations.bestChatModel(5, 8))
    }

    @Test fun retiredGemma3IsNotOfferedAndGemma4RemainsAvailable() {
        assertNull(VerifiedModelDownloads.find("gemma3-1b"))
        assertFalse(ModelCatalog.models.any { it.id == "gemma3-1b" })
        assertFalse(VerifiedModelDownloads.isExperimental("gemma3-1b"))
        assertFalse(au.datacube.app.data.rag.AuConversationContext.compactModel("gemma3-1b"))
        assertTrue(requireNotNull(VerifiedModelDownloads.find("gemma-4-e2b")).directDownload)
        assertTrue(requireNotNull(VerifiedModelDownloads.find("gemma-4-e4b")).directDownload)
    }

    @Test fun qwen2AlternativeHasSeparateIdAndVerifiedArtifact() {
        val alternative = requireNotNull(VerifiedModelDownloads.find("qwen2-0.5b-litert"))
        assertEquals("0f01cc004b8eb62b92ba6be85ed05a248ba0d2f78af94c4949b313eccfb4c157", alternative.sha256)
        assertTrue(alternative.url.contains("/resolve/0e209e163e1bc302c19d0fb67101e6ca2cdd1fcb/"))
        assertTrue(alternative.directDownload)
        assertTrue(VerifiedModelDownloads.isExperimental(alternative.modelId))
        assertNull(VerifiedModelDownloads.find("qwen2.5-0.5b"))
        assertTrue(au.datacube.app.data.rag.AuConversationContext.compactModel(alternative.modelId))
    }

    @Test fun candidateModelsAreNotDownloadableOrAutomaticallySelected() {
        for (id in listOf("qwen2.5-0.5b")) {
            assertEquals(ModelRole.GENERATION, ModelCatalog.find(id).role)
            assertNull(VerifiedModelDownloads.find(id))
        }
    }
}
