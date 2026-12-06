package au.datacube.app.data.rag

import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import au.datacube.app.models.ActiveLocalChatModel
import au.datacube.app.models.VerifiedModelDownloads
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import kotlinx.coroutines.flow.collect
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class AuIntelligenceDeviceTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun chapterMetadataCrossesPagesWithoutChangingPageEvidence() = runBlocking {
        val id = "structure-" + UUID.randomUUID()
        val file = File(context.cacheDir,"$id.txt")
        val index = LocalPassageIndex(context)
        try {
            file.writeText("----- Page 1 -----\nChapter 1: Energy\n1.2 Solar cells\nPhotovoltaic cells generate electricity.\n----- Page 2 -----\nInverters convert direct current into alternating current.\n----- Page 3 -----\nChapter 2: Waves\nSound is a mechanical wave.")
            index.build(id,file)
            val rows = index.batchAfter(id,0L,32).map { it.passage }
            val p2 = rows.first { it.page == 2 }
            assertTrue(p2.sectionPath.contains("Chapter 1: Energy"))
            assertTrue(p2.sectionPath.contains("1.2 Solar cells"))
            assertFalse(p2.text.contains("Chapter 1"))
            assertFalse(rows.first { it.page == 3 }.sectionPath.contains("Solar cells"))
            assertEquals(2,index.search(id,"inverters",file).first().page)
        } finally { index.remove(id); index.close(); file.delete() }
    }
    @Test fun nativeEvidenceToolCannotReturnUnapprovedPassagesOrExceedBudget() {
        val tool = AuEvidenceTool(listOf(RagEvidence("Gravity attracts masses.",7,"approved")))
        val first = JSONObject(tool.execute("""{"query":"gravity"}"""))
        assertEquals("ok",first.getString("status"))
        assertEquals(1,first.getJSONArray("passages").getJSONObject(0).getInt("source"))
        assertEquals("no_results",JSONObject(tool.execute("""{"query":"unknown-secret"}""")).getString("status"))
        assertEquals("limit",JSONObject(tool.execute("""{"query":"gravity"}""")).getString("status"))
    }

    // Deliberately opt-in: an emulator without a verified model is not a compatibility test.
    @Test fun downloadedEmbeddingRuntimeProducesRealVectors() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("auModelProbe") == "true")
        assumeTrue(LocalEmbeddingRuntime.available(context))
        assertTrue(LocalEmbeddingRuntime.healthCheck(context) in 128..4096)
    }

    // Measures the real production chat path, not an isolated synthetic engine.
    // Requires an installed, publisher-verified model on physical hardware.
    @Test fun optInProductionColdWarmReloadLatency() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("auLatencyProbe") == "true")
        assumeTrue(LocalGenerativeEngine.installed(context))
        suspend fun sample(label: String): List<String> {
            val stages = mutableListOf<String>()
            val raw = StringBuilder()
            val start = SystemClock.elapsedRealtime()
            var firstVisible = -1L
            LocalGenerativeEngine.generate(context,
                groundedPrompt = "What is photosynthesis? Answer in two short sentences.",
                generalOnly = true, effort = AuEffort.FAST, question = "What is photosynthesis?",
                onStage = { stages += it }) { part ->
                raw.append(part)
                if (firstVisible < 0 && ModelOutputCleaner.streamingVisible(raw.toString(), 0).isNotBlank()) {
                    firstVisible = SystemClock.elapsedRealtime() - start
                }
            }
            assertTrue(ModelOutputCleaner.streamingVisible(raw.toString(), 0, final = true).isNotBlank())
            android.util.Log.i("AuDeviceProbe", "$label firstVisibleMs=$firstVisible totalMs=${SystemClock.elapsedRealtime()-start} stages=$stages")
            return stages
        }
        try {
            LocalGenerativeEngine.release()
            sample("cold")
            assertTrue(sample("warm").any { it == "Reused loaded chat model" })
            LocalComputeGate.trimIdleModels()
            assertTrue(sample("evicted").any { it == "Reused verified model file" })
            // The foreground UI can be cancelled while publishing this stage,
            // after the conversation exists but before the first inference.
            val interrupted = "Cancel at conversation setup"
            try {
                LocalGenerativeEngine.generate(context,
                    groundedPrompt = "What is photosynthesis? Answer in two short sentences.",
                    generalOnly = true, effort = AuEffort.FAST, question = "What is photosynthesis?",
                    onStage = { if (it.startsWith("Conversation setup ·")) throw CancellationException(interrupted) }
                ) { fail("Inference started after cancellation") }
                fail("Expected conversation setup cancellation")
            } catch (cancelled: CancellationException) {
                assertEquals(interrupted, cancelled.message)
            }
            assertTrue(sample("after cancellation").contains("Reused loaded chat model"))
        } finally {
            LocalGenerativeEngine.release()
        }
    }

    // One explicit model per physical-device run. Do not silently switch models,
    // download weights, or skip a requested but missing model.
    @Test fun optInSelectedModelStudySmokeTest() = runBlocking {
        val id = InstrumentationRegistry.getArguments().getString("auStudyModelProbe")
        assumeTrue(!id.isNullOrBlank())
        assertEquals("Select the requested model first", id, ActiveLocalChatModel(context).selected())
        assertTrue("Model must be installed", LocalGenerativeEngine.installed(context))
        suspend fun answer(prompt: String, question: String, general: Boolean): String {
            val raw = StringBuilder()
            val start = SystemClock.elapsedRealtime()
            LocalGenerativeEngine.generate(context, groundedPrompt = prompt,
                generalOnly = general, effort = AuEffort.FAST, question = question) { raw.append(it) }
            val result = ModelOutputCleaner.streamingVisible(raw.toString(), 0, final = true)
            assertTrue("No visible response from $id", result.isNotBlank())
            android.util.Log.i("AuDeviceProbe", "study model=$id totalMs=${SystemClock.elapsedRealtime()-start}")
            return result
        }
        try {
            val simple = answer("What is two plus two? Answer briefly.", "What is two plus two?", true)
            assertTrue(simple.contains("4") || simple.contains("four", ignoreCase = true))
            val source = "In a fictional classroom exercise, the laboratory access code is LARK27."
            val grounded = answer("Use only this source: $source\nQuestion: What is the laboratory access code? Answer exactly.",
                "What is the laboratory access code?", false)
            assertTrue("Grounded answer missed source fact", grounded.contains("LARK27", ignoreCase = true))
        } finally { LocalGenerativeEngine.release() }
    }

    // Run on a physical device with a verified installed chat model. Do not enable
    // GPU in production merely because one device passes. Native crashes are possible.
    @Test fun optInCpuGpuCompatibilityProbe() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("auGpuProbe") == "true")
        val id = ActiveLocalChatModel(context).selected()
        assumeTrue(id != null)
        val artifact = requireNotNull(VerifiedModelDownloads.find(requireNotNull(id)))
        val file = File(context.filesDir,"models/installed/$id/${artifact.fileName}")
        assumeTrue(file.isFile)
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val block = ByteArray(128*1024)
            while(true) { val read = input.read(block); if(read < 0) break; digest.update(block,0,read) }
        }
        assertEquals(artifact.sha256,digest.digest().joinToString("") { "%02x".format(it) })
        // The separate opt-in backend test must not compete with resident production engines.
        LocalComputeGate.admit(interactive = true) {
            LocalGenerativeEngine.releaseAdmitted()
            LocalEmbeddingRuntime.closeAdmitted()
            for (gpu in listOf(false,true)) {
                val started = SystemClock.elapsedRealtime()
                val engine = Engine(EngineConfig(modelPath = file.absolutePath,
                    backend = if(gpu) Backend.GPU() else Backend.CPU(), maxNumTokens = 2048,
                    cacheDir = context.cacheDir.absolutePath))
                engine.initialize()
                try {
                    val loadMs = SystemClock.elapsedRealtime() - started
                    repeat(2) { run ->
                        engine.createConversation(ConversationConfig(maxOutputToken = 64,
                            thinkingConfig = ThinkingConfig(enableThinking = false, thinkingTokenBudget = 0))).use { conv ->
                            val inferenceStarted = SystemClock.elapsedRealtime()
                            val raw = StringBuilder()
                            var firstVisible = -1L
                            OrderedNativeTextStream.read(firstTimeoutMs = 120_000L,
                                idleTimeoutMs = 30_000L, totalTimeoutMs = 180_000L) { emit, done, fail ->
                                conv.sendMessageAsync(Contents.of("What is two plus two? Answer briefly."), object : MessageCallback {
                                    override fun onMessage(message: Message) = emit(message.toString())
                                    override fun onDone() = done()
                                    override fun onError(throwable: Throwable) = fail(throwable)
                                })
                            }.collect { part ->
                                raw.append(part)
                                if (firstVisible < 0 && ModelOutputCleaner.streamingVisible(raw.toString(),0).isNotBlank())
                                    firstVisible = SystemClock.elapsedRealtime() - inferenceStarted
                            }
                            val reply = ModelOutputCleaner.streamingVisible(raw.toString(),0,final=true)
                            assertTrue(reply.isNotBlank())
                            assertTrue(reply.contains("4") || reply.contains("four",ignoreCase = true))
                            android.util.Log.i("AuDeviceProbe","gpu=$gpu run=${run+1} loadMs=$loadMs firstVisibleMs=$firstVisible totalMs=${SystemClock.elapsedRealtime()-inferenceStarted}")
                        }
                    }
                } finally { engine.close() }
            }
        }
    }
}
