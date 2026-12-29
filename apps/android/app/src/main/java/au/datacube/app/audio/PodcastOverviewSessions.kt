package au.datacube.app.audio


import android.content.Context
import au.datacube.app.work.AuBackgroundWork
import au.datacube.app.notifications.LocalNotificationService
import au.datacube.app.notifications.TaskDestination
import android.os.SystemClock
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import au.datacube.app.data.rag.LocalGenerativeEngine
import au.datacube.app.data.rag.ModelOutputCleaner
import au.datacube.app.data.ExtractedTextStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.json.JSONObject

/** Serialize small transcript commits with invalidation/deletion. A retired
 * session can never write or publish again, even after a replacement opens. */
internal class PodcastTranscriptLifetime {
    private var revision = 0L
    private var retired = false

    @Synchronized fun ticket(): Long? = if (retired) null else revision

    @Synchronized fun runIfCurrent(ticket: Long, action: () -> Unit): Boolean {
        if (retired || ticket != revision) return false
        action()
        return true
    }

    @Synchronized fun invalidate(retire: Boolean = false, cleanup: () -> Unit = {}) {
        revision++
        retired = retired || retire
        cleanup()
    }
}

/**
 * A document-owned, on-device podcast draft. The generation job survives
 * screen navigation while the app process stays alive. Published dialogue
 * is atomically cached for reopening without regenerating.
 */
class PodcastOverviewSession(private val documentId: String) {
    val turns = mutableStateListOf<PodcastTurn>()
    var stage by mutableStateOf("")
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var generating by mutableStateOf(false)
        private set

    var depth by mutableStateOf(PodcastDepth.AUTO)
    var totalChapters by mutableStateOf(0)
        private set
    var replacing by mutableStateOf(false)
        private set
    private data class Plan(val count: Int, val depth: PodcastDepth, val source: Int, val compact: Boolean)
    private var plan: Plan? = null
    val canContinue get() = !generating && turns.isNotEmpty() && turns.size < totalChapters

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val transcriptLifetime = PodcastTranscriptLifetime()
    private var job: Job? = null
    private var playbackJob: Job? = null
    var paused by mutableStateOf(false)
        private set
    @Volatile private var pauseRequested = false
    private var neuralPlayback = false
    var listening by mutableStateOf(false)
        private set
    var activeSpeakerIndex by mutableStateOf(-1)
        private set
    var resumeTurn by mutableStateOf(0)
        private set
    var playbackStage by mutableStateOf("")
        private set
    var playbackError by mutableStateOf<String?>(null)
        private set

    var positionMs by mutableStateOf(0L)
        private set
    var durationMs by mutableStateOf(0L)
        private set
    var waveform by mutableStateOf<List<Float>>(emptyList())
        private set
    var voiceNotice by mutableStateOf<String?>(null)
        private set
    private val pendingSeek = AtomicLong(-1L)
    private var playbackRevision = 0
    val chapterTimes = androidx.compose.runtime.mutableStateMapOf<Int, Long>()
    var bookmarkedTurn by mutableStateOf<Int?>(null)
    var playbackRate by mutableStateOf<Float?>(null)
        private set
    var mobileNarrator by mutableStateOf<Boolean?>(null)
        private set

    fun playFrom(context: Context, turn: Int, mobile: Boolean, speed: Float) {
        if (replacing || turn !in turns.indices) return
        stopPlayback()
        resumeTurn = turn
        play(context, mobile, speed)
    }

    fun seek(target: Long) {
        if (!listening || durationMs <= 0) return
        val bounded = target.coerceIn(0L,durationMs)
        positionMs = bounded
        pendingSeek.set(bounded)
    }

    fun play(context: Context, mobileVoice: Boolean, speed: Float) {
        if (listening || replacing || resumeTurn !in turns.indices) return
        val app = context.applicationContext
        val token = ++playbackRevision
        val startTurn = resumeTurn
        val dialogue = if (totalChapters > 0) turns.take(startTurn + 1) else turns.toList()
        var advance = false
        playbackRate = speed
        mobileNarrator = mobileVoice
        chapterTimes.clear()
        chapterTimes[startTurn] = 0L
        playbackError = null
        voiceNotice = null
        paused = false
        pauseRequested = false
        pendingSeek.set(-1L)
        neuralPlayback = !mobileVoice
        listening = true
        positionMs = 0L
        durationMs = 0L
        waveform = emptyList()
        activeSpeakerIndex = -1
        playbackStage = if (startTurn == 0) "Preparing the voices" else "Resuming part ${startTurn + 1}"
        playbackJob = AuAudioPlayback.launch(app, "Preparing or playing podcast", destination = TaskDestination.document(documentId, 4), onPodcastInterrupted = ::pauseForForegroundVoice, onSystemInterrupted = { pauseForExternalAudio() }, onFinished = {
            if (token == playbackRevision) {
                val playbackJobWasActive = playbackJob?.isCancelled == false
                listening = false
                activeSpeakerIndex = -1
                playbackJob = null
                if (advance && playbackJobWasActive && resumeTurn in turns.indices) play(app, mobileVoice, speed)
            }
        }) {
            var offset = startTurn
            val directory = File(app.cacheDir, "podcast-stream/" + UUID.randomUUID().toString())
            try {
                val onSpeaker: suspend (Int) -> Unit = { index ->
                    withContext(Dispatchers.Main.immediate) {
                        if (token == playbackRevision) {
                            activeSpeakerIndex = (offset+index).coerceIn(0,dialogue.lastIndex)
                            resumeTurn = activeSpeakerIndex
                            if (activeSpeakerIndex !in chapterTimes) chapterTimes[activeSpeakerIndex] = positionMs
                        }
                    }
                }
                val onStage: suspend (String) -> Unit = { value ->
                    withContext(Dispatchers.Main.immediate) { if (token == playbackRevision) playbackStage = value }
                }
                val progress: suspend (Long, Long) -> Unit = { position, duration ->
                    withContext(Dispatchers.Main.immediate) {
                        if (token == playbackRevision) { positionMs = position; durationMs = duration }
                    }
                }
                val levels: suspend (List<Float>) -> Unit = { value ->
                    withContext(Dispatchers.Main.immediate) { if (token == playbackRevision) waveform = value }
                }
                val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
                val memory = android.app.ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
                var useAndroid = mobileVoice || generating || !NeuralNarration.installed(app) || manager?.isLowRamDevice == true || memory.lowMemory
                if (useAndroid && !mobileVoice) voiceNotice = if (generating)
                    "Using Android voice while writing" else "Using Android voice to conserve memory"
                if (!useAndroid) {
                    // Only a lack of actual playback progress triggers fallback; user pauses do not.
                    var watchdogTriggered = false
                    try {
                        coroutineScope {
                            val lastPosition = AtomicLong(0L)
                            val lastMovement = AtomicLong(SystemClock.elapsedRealtime())
                            val neural = async {
                                NeuralNarration.speakDialogue(app, dialogue.drop(offset), speed, onSpeaker, onStage,
                                    cacheDirectory = File(app.filesDir, "podcast-audio/$documentId"),
                                    isPaused = { pauseRequested }, onProgress = { position, duration ->
                                        progress(position,duration)
                                        if (position != lastPosition.getAndSet(position)) lastMovement.set(SystemClock.elapsedRealtime())
                                    }, onWaveform = levels, takeSeekMs = { pendingSeek.getAndSet(-1L).takeIf { it >= 0L } })
                            }
                            val watchdog = launch {
                                while (neural.isActive) {
                                    delay(500)
                                    if (pauseRequested) lastMovement.set(SystemClock.elapsedRealtime())
                                    else if (SystemClock.elapsedRealtime()-lastMovement.get() >= 15_000L) {
                                        watchdogTriggered = true
                                        neural.cancel()
                                        break
                                    }
                                }
                            }
                            try { neural.await() } finally { watchdog.cancel() }
                        }
                    } catch (cancelled: CancellationException) {
                        if (!watchdogTriggered || !currentCoroutineContext().isActive) throw cancelled
                        useAndroid = true
                    } catch (_: Exception) { useAndroid = true }
                    if (useAndroid) {
                        offset = activeSpeakerIndex.coerceAtLeast(startTurn)
                        chapterTimes.clear()
                        chapterTimes[offset] = 0L
                        voiceNotice = "Kokoro stalled · Android voice continues from the current part; timeline restarts for remaining audio"
                        positionMs = 0L; durationMs = 0L; waveform = emptyList()
                        pendingSeek.set(-1L)
                    }
                }
                if (useAndroid) {
                    neuralPlayback = false
                    ProgressiveAndroidSpeech.play(app, dialogue.drop(offset), speed, directory,
                        distinguishSpeakers = false, isPaused = { pauseRequested },
                        takeSeekMs = { pendingSeek.getAndSet(-1L).takeIf { it >= 0L } },
                        onProgress = progress, onWaveform = levels, onSpeaker = onSpeaker, onStage = onStage,
                        onBoundary = { index, start ->
                            if (token == playbackRevision && offset + index !in chapterTimes)
                                chapterTimes[offset + index] = start
                        })
                }
                if (token == playbackRevision) {
                    advance = startTurn + 1 < totalChapters
                    resumeTurn = if (advance) startTurn + 1 else 0
                    if (totalChapters > 0) {
                        positionMs = 0L
                        durationMs = 0L
                        waveform = emptyList()
                        chapterTimes.clear()
                    }
                    playbackStage = if (advance) "Next chapter" else "Completed"
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (token == playbackRevision) {
                    playbackError = failure.message ?: "Audio playback failed."
                    playbackStage = "Playback interrupted · retry to resume the current part"
                }
            } finally {
                if (token == playbackRevision) {
                    paused = false
                    pauseRequested = false
                    activeSpeakerIndex = -1
                }
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { directory.deleteRecursively() }
            }
        }
    }

    fun togglePlaybackPause() {
        if (!listening) return
        pauseRequested = !pauseRequested
        paused = pauseRequested
        playbackStage = if (paused) "Paused" else "Continuing audio"
    }

    /** Release the shared native audio slot, retaining the current speaker turn
     * so a later explicit Play resumes the podcast rather than restarting it. */
    private fun pauseForForegroundVoice() = pauseForExternalAudio("Paused for voice playback")

    private fun pauseForExternalAudio(stage: String = "Paused by Android audio control · tap Play to resume") {
        playbackRevision++
        playbackJob?.cancel()
        playbackJob = null
        listening = false
        paused = true
        pauseRequested = false
        activeSpeakerIndex = -1
        playbackStage = stage
    }

    fun stopPlayback() {
        playbackRevision++
        playbackJob?.cancel()
        playbackJob = null
        listening = false
        paused = false
        pauseRequested = false
        activeSpeakerIndex = -1
        playbackStage = "Stopped"
    }
    fun restartPlayback() {
        if (!listening) { resumeTurn = 0; positionMs = 0L }
    }
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        val ticket = transcriptLifetime.ticket() ?: return
        loaded = true
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { loadFile(context.filesDir) }.getOrNull()
            }
            transcriptLifetime.runIfCurrent(ticket) {
                if (!generating && turns.isEmpty() && saved != null) {
                    plan = saved.second
                    totalChapters = plan?.count ?: 0
                    turns.addAll(saved.first)
                }
            }
        }
    }

    fun generate(context: Context, documentName: String, extractedText: String, onFailure: (() -> Unit)? = null) =
        writeLesson(context, documentName, extractedText, null, onFailure)

    fun continueLesson(context: Context, documentName: String, extractedText: String) {
        if (canContinue) writeLesson(context, documentName, extractedText, plan ?: return, null)
    }

    fun stopWriting() { job?.cancel() }

    private fun writeLesson(context: Context, documentName: String, extractedText: String,
                            resume: Plan?, onFailure: (() -> Unit)?) {
        val ticket = transcriptLifetime.ticket()
        if (generating || listening || ticket == null || extractedText.isBlank()) {
            onFailure?.invoke()
            return
        }
        val selected = resume?.depth ?: depth
        val written = if (resume == null) mutableListOf<PodcastTurn>() else turns.toMutableList()
        val avoid = if (resume == null) turns.firstOrNull()?.text.orEmpty().take(150) else ""
        error = null
        stage = "Planning your lesson"
        generating = true
        replacing = resume == null
        val app = context.applicationContext
        job = scope.launch {
            var published = false
            try {
                val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
                val memory = android.app.ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
                val compact = resume?.compact ?: (manager?.isLowRamDevice == true || memory.lowMemory ||
                    memory.totalMem in 1L..4_294_967_296L)
                val (chapters, next) = withContext(Dispatchers.IO) {
                    val source = ExtractedTextStore.fileFor(app.filesDir, documentId)
                    val samples = PodcastSourceSampler.sample(source, documentId, extractedText, lesson = true)
                    val parts = PodcastLessonPlan.plan(samples, selected, compact)
                    parts to Plan(parts.size, selected, samples.map { it.text }.hashCode(), compact)
                }
                check(resume == null || resume == next) { "The document changed. Create a new lesson." }
                for (index in written.size until chapters.size) {
                    currentCoroutineContext().ensureActive()
                    val chapter = chapters[index]
                    val label = "Chapter ${index + 1} of ${chapters.size}"
                    val prompt = PodcastLessonPlan.instructions(documentName, chapter, index,
                        chapters.size, written.lastOrNull()?.text.orEmpty(), avoid)
                    suspend fun narrate(retry: Boolean): PodcastTurn {
                        val raw = StringBuilder()
                        stage = if (retry) "$label · Revising" else "$label · Writing"
                        val instructions = if (retry) prompt +
                            " Use shorter complete paragraphs, at least sixty words, and no new numbers." else prompt
                        kotlinx.coroutines.withTimeoutOrNull(180_000L) {
                            LocalGenerativeEngine.generate(app, instructions, studyTask = true, studyVisuals = false,
                                interactiveStudy = true, studyOutputTokens = chapter.tokens,
                                onStage = { event -> withContext(Dispatchers.Main) { stage = "$label · $event" } }
                            ) { part ->
                                check(raw.length + part.length <= 12_000) { "Chapter too long. Try again." }
                                raw.append(part)
                            }
                            true
                        } ?: error("$label timed out. Try a smaller model.")
                        return PodcastLessonPlan.validate(ModelOutputCleaner.visible(raw.toString(),
                            chapter.evidence.size), chapter, written)
                    }
                    written += try {
                        narrate(false)
                    } catch (_: IllegalArgumentException) {
                        currentCoroutineContext().ensureActive()
                        narrate(true)
                    }
                    currentCoroutineContext().ensureActive()
                    // A checkpoint and its reward ownership must survive cancellation together.
                    withContext(kotlinx.coroutines.NonCancellable) {
                        val committed = withContext(Dispatchers.IO) {
                            transcriptLifetime.runIfCurrent(ticket) {
                                saveFile(app.filesDir, written, next)
                                if (index == 0) runCatching {
                                    File(app.filesDir, "podcast-audio/$documentId").deleteRecursively()
                                }
                            }
                        }
                        if (!committed) throw CancellationException("Lesson no longer active")
                        published = true
                        transcriptLifetime.runIfCurrent(ticket) {
                            if (index == 0) {
                                resumeTurn = 0
                                positionMs = 0L
                                durationMs = 0L
                                waveform = emptyList()
                                chapterTimes.clear()
                                bookmarkedTurn = null
                                playbackStage = ""
                                playbackError = null
                                voiceNotice = null
                                turns.clear()
                                plan = next
                                totalChapters = next.count
                            }
                            turns.add(written.last())
                            replacing = false
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                transcriptLifetime.runIfCurrent(ticket) {
                    LocalNotificationService(app).showAiReady("$documentId-podcast", "Podcast is ready",
                        TaskDestination.document(documentId, 4))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "AU couldn't prepare the lesson. Try again."
            } finally {
                generating = false
                replacing = false
                stage = ""
                job = null
                if (!published) onFailure?.invoke()
            }
        }
        job?.let { AuBackgroundWork.track(app, it, "Preparing audio lesson", TaskDestination.document(documentId, 4)) }
    }

    fun stop() {
        job?.cancel()
        stopPlayback()
    }

    private fun fileFor(dir: File): File {
        require(documentId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) {
            "Invalid document ID"
        }
        return File(dir, "podcast-dialogues/$documentId.json")
    }

    private fun loadFile(dir: File): Pair<List<PodcastTurn>, Plan?>? {
        val file = fileFor(dir)
        if (!file.isFile || file.length() !in 5L..512_000L) return null
        val json = JSONObject(AtomicFile(file).openRead().bufferedReader().use { it.readText() })
        val version = json.optInt("version")
        if (version !in 1..2) return null
        val array = json.optJSONArray("turns") ?: return null
        if (array.length() !in 1..PodcastLessonPlan.MAX_CHAPTERS) return null
        val entries = (0 until array.length()).map { i ->
            val entry = array.optJSONObject(i) ?: return@map null
            val speaker = entry.opt("speaker") as? String ?: return@map null
            val words = entry.opt("text") as? String ?: return@map null
            val role = runCatching { PodcastSpeaker.valueOf(speaker) }.getOrNull() ?: return@map null
            PodcastTurn(role, words)
        }
        if (version == 1) return PodcastDialogue.restore(entries) to null
        val saved = Plan(json.getInt("count"), PodcastDepth.valueOf(json.getString("depth")),
            json.getInt("source"), json.getBoolean("compact"))
        val script = entries.requireNoNulls()
        require(PodcastLessonPlan.validSaved(script, saved.count))
        return script to saved
    }

    private fun saveFile(dir: File, script: List<PodcastTurn>, next: Plan) {
        val file = fileFor(dir)
        require(file.parentFile?.mkdirs() == true || file.parentFile?.isDirectory == true)
        val json = JSONObject().put("version", 2).put("count", next.count)
            .put("depth", next.depth.name).put("source", next.source).put("compact", next.compact)
        val array = JSONArray()
        script.forEach {
            array.put(JSONObject().put("speaker", it.speaker.name).put("text", it.text))
        }
        json.put("turns", array)
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= 512_000)
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(bytes)
            atomic.finishWrite(out)
        } catch (failure: Exception) {
            atomic.failWrite(out)
            throw failure
        }
    }

    fun clearLocal(context: Context) {
        stop()
        File(context.filesDir, "podcast-audio/$documentId").deleteRecursively()
        resumeTurn = 0
        turns.clear()
        plan = null
        totalChapters = 0
        transcriptLifetime.invalidate {
            AtomicFile(fileFor(context.filesDir)).delete()
        }
    }

    companion object {
        private val sessions = ConcurrentHashMap<String, PodcastOverviewSession>()

        fun get(documentId: String, context: Context): PodcastOverviewSession {
            require(documentId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
            val session = sessions.computeIfAbsent(documentId) { PodcastOverviewSession(it) }
            session.load(context.applicationContext)
            return session
        }

        fun delete(documentId: String, filesDir: File) {
            require(documentId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
            val session = sessions.remove(documentId)
            val removeTranscript = { AtomicFile(File(filesDir, "podcast-dialogues/$documentId.json")).delete() }
            if (session != null) {
                session.transcriptLifetime.invalidate(retire = true, cleanup = removeTranscript)
                session.stop()
            } else removeTranscript()
            File(filesDir, "podcast-audio/$documentId").deleteRecursively()
        }

        fun stopAll() {
            sessions.values.forEach {
                it.transcriptLifetime.invalidate(retire = true)
                it.stop()
            }
            sessions.clear()
        }
    }
}
