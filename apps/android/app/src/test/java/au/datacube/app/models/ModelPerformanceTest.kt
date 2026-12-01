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
    @Test fun candidateModelsAreNotDownloadableOrAutomaticallySelected() {
        for (id in listOf("smollm2-360m","qwen2.5-0.5b","gemma3-1b","qwen2.5-1.5b","qwen3-1.7b")) {
            assertEquals(ModelRole.GENERATION, ModelCatalog.find(id).role)
            assertNull(VerifiedModelDownloads.find(id))
        }
    }
}
