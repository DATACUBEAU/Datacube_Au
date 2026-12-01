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
    @Test fun candidateModelsAreNotDownloadableOrAutomaticallySelected() {
        for (id in listOf("qwen2.5-0.5b","gemma3-1b","qwen2.5-1.5b","qwen3-1.7b")) {
            assertEquals(ModelRole.GENERATION, ModelCatalog.find(id).role)
            assertNull(VerifiedModelDownloads.find(id))
        }
    }
}
