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
    @Test fun mediumModelsUsePinnedReviewedExportsAndRemainExperimental() {
        requireNotNull(VerifiedModelDownloads.find("qwen2.5-1.5b")).let {
            assertEquals("c4a9b7289365ab80fe599b844b77ad253eb3c53fb0e5d963d699146a6f01255e", it.sha256)
            assertTrue(it.url.contains("/resolve/5e6e7a58d03777898b31330a15d2e0a5a9107de3/"))
            assertTrue(it.fileName.endsWith(".litertlm"))
            assertTrue(VerifiedModelDownloads.isExperimental(it.modelId))
        }
        requireNotNull(VerifiedModelDownloads.find("qwen3-1.7b")).let {
            assertEquals("2eeffef7b51bc3e1225ea69fe7aa5f417397934b56a5b6c20cc068d6fd2c918b", it.sha256)
            assertTrue(it.url.contains("/resolve/d9b8a9126e5ac18591306eacd4311ba43b92421e/"))
            assertTrue(it.fileName.endsWith(".litertlm"))
            assertTrue(VerifiedModelDownloads.isExperimental(it.modelId))
        }
        assertEquals("qwen3-0.6b-litert", ModelRecommendations.bestChatModel(5, 8))
    }
    @Test fun candidateModelsAreNotDownloadableOrAutomaticallySelected() {
        for (id in listOf("qwen2.5-0.5b","gemma3-1b")) {
            assertEquals(ModelRole.GENERATION, ModelCatalog.find(id).role)
            assertNull(VerifiedModelDownloads.find(id))
        }
    }
}
