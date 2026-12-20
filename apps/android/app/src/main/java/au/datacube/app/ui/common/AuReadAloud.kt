package au.datacube.app.ui.common

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import au.datacube.app.audio.SpeechWaveform
import au.datacube.app.audio.ProgressiveAndroidSpeech
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import au.datacube.app.audio.AuAudioPlayback
import au.datacube.app.audio.NeuralNarration
import au.datacube.app.audio.OfflineNarrationPreferences
import au.datacube.app.audio.SmoothOfflineNarration
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

internal data class PreparedSpeechPart(val file: File, val durationMs: Long)

/** One selected private audio cache, shared with the existing playback coordinator.
 * A completed or paused response can replay without regenerating the voice.
 */
internal class AuReadAloudState(private val context: Context, private val scope: CoroutineScope) {
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var active by mutableStateOf<Int?>(null)
        private set
    var voiceLabel by mutableStateOf("")
        private set
    var stage by mutableStateOf("")
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var waveform by mutableStateOf<List<Float>>(emptyList())
        private set
    var preparing by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var revision = 0
    private var directory: File? = null
    private var parts = emptyList<PreparedSpeechPart>()
    private var cacheKey = ""
    var streaming by mutableStateOf(false)
        private set
    @Volatile private var streamPaused = false
    private var playbackSpeed = 1f
    private val pendingSeek = java.util.concurrent.atomic.AtomicLong(-1L)
    var notice by mutableStateOf<String?>(null)
        private set
    private var directTurns = emptyList<au.datacube.app.audio.PodcastTurn>()
    var directIndex by mutableIntStateOf(0)
        private set
    val directCount: Int get() = directTurns.size
    val directMode: Boolean get() = directTurns.isNotEmpty()
    val fraction: Float get() = if (directMode) directIndex.toFloat() / directCount.coerceAtLeast(1)
        else if (durationMs > 0) positionMs.toFloat() / durationMs else 0f
    val canSeek: Boolean get() = directMode || (durationMs > 0 && (streaming || (!preparing && parts.isNotEmpty())))
    fun seekPosition(targetMs: Long) {
        val target = targetMs.coerceIn(0L,durationMs)
        if (streaming) { pendingSeek.set(target); positionMs = target }
        else seekTo(target)
    }
    fun seekFraction(value: Float) {
        val fraction = value.coerceIn(0f, 1f)
        if (!directMode) {
            val target = (durationMs * fraction).toLong()
            if (streaming) { pendingSeek.set(target); positionMs = target } else seekTo(target)
            return
        }
        val resume = AuAudioPlayback.owns(job)
        revision++
        job?.cancel()
        playing = false
        directIndex = (fraction * directCount).toInt().coerceIn(0, directCount)
        stage = if (directIndex >= directCount) "Completed" else "Paused"
        if (resume && directIndex < directCount) startDirect()
    }
    val canToggle: Boolean get() = streaming || (!preparing && (directMode || parts.isNotEmpty()))

    val neuralAvailable: Boolean get() = NeuralNarration.installed(context)

    fun stop() {
        revision++
        val oldJob = job
        val oldDirectory = directory
        oldJob?.cancel()
        job = null
        directory = null
        parts = emptyList()
        directTurns = emptyList()
        directIndex = 0
        waveform = emptyList()
        cacheKey = ""
        active = null
        stage = ""
        error = null
        notice = null
        pendingSeek.set(-1L)
        preparing = false
        playing = false
        streaming = false
        streamPaused = false
        positionMs = 0
        durationMs = 0
        if (oldDirectory != null) scope.launch(Dispatchers.IO) {
            oldJob?.join()
            oldDirectory.deleteRecursively()
        }
    }

    fun playAndroid(id: Int, answer: String) = play(id, answer, true, OfflineNarrationPreferences(context).neuralVoice)
    fun playKokoro(id: Int, answer: String) = play(id, answer, false, OfflineNarrationPreferences(context).neuralVoice)

    fun playPreferred(id: Int, answer: String) {
        val preference = OfflineNarrationPreferences(context)
        val system = preference.readAloudEngine != "kokoro"
        play(id, answer, system, preference.neuralVoice)
    }

    private fun play(id: Int, answer: String, system: Boolean, neuralVoice: String) {
        val plain = AuSpokenResponse.format(answer)
        if (plain.isBlank()) return
        val preference = OfflineNarrationPreferences(context)
        val key = "${if (system) "android" else neuralVoice}:${preference.speed}:${preference.pitch}:${preference.voiceName}:$plain"
        if (active == id && cacheKey == key && (preparing || streaming || parts.isNotEmpty() || directMode)) {
            if (!preparing) toggle()
            return
        }
        AuReadAloudSessions.activate(this)
        stop()
        active = id
        cacheKey = key
        playbackSpeed = preference.speed
        voiceLabel = if (system) "Offline Android voice" else NeuralNarration.presetVoices[neuralVoice] ?: "Kokoro"
        if (!system && !neuralAvailable) {
            play(id, answer, true, neuralVoice)
            notice = "Kokoro is unavailable · using Android voice"
            return
        }
        if (!system) {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            val memory = android.app.ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
            if (manager?.isLowRamDevice == true || memory.lowMemory) {
                play(id, answer, true, neuralVoice)
                notice = "Device memory is constrained · using Android voice"
                return
            }
        }
        if (plain.length > 128_000) {
            error = "This response is too long for one audio session. Open a shorter section."
            stage = "Voice unavailable"
            return
        }
        if (system) {
            val target = File(context.cacheDir, "au-read-aloud/" + UUID.randomUUID().toString())
            directory = target
            preparing = true
            stage = "Preparing Android audio"
            val token = ++revision
            val turns = au.datacube.app.audio.NeuralTextSegmenter.split(plain, maxChunk = 320, maxText = 12_000)
                .map { au.datacube.app.audio.PodcastTurn(au.datacube.app.audio.PodcastSpeaker.GUIDE, it) }
            // Android synthesizes at the selected rate; cached playback must not apply it twice.
            playbackSpeed = 1f
            job = AuAudioPlayback.launch(context, "Reading response aloud", onSystemInterrupted = { reportSystemInterruption(token) }, onFinished = { finish(token) }) {
                try {
                    val ready = ProgressiveAndroidSpeech.play(context, turns, preference.speed, target,
                        isPaused = { streamPaused },
                        takeSeekMs = { pendingSeek.getAndSet(-1L).takeIf { it >= 0L } },
                        onProgress = { position, duration ->
                            if (token == revision) {
                                positionMs = position; durationMs = duration
                                if (duration > 0L) { streaming = true; preparing = false }
                            }
                        },
                        onWaveform = { if (token == revision) waveform = it },
                        onStage = { if (token == revision) stage = it },
                        onStarted = { if (token == revision) playing = !streamPaused })
                    if (token == revision) {
                        parts = ready.map { PreparedSpeechPart(it.file, it.durationMs) }
                        durationMs = parts.sumOf { it.durationMs }
                        positionMs = durationMs
                        streaming = false
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) {
                    if (token == revision) error = failure.message ?: "Android offline voice could not prepare audio."
                }
            }
            return
        }
        val target = File(context.cacheDir, "au-read-aloud/" + UUID.randomUUID().toString())
        directory = target
        preparing = true
        stage = "Preparing audio"
        val token = ++revision
        job = AuAudioPlayback.launch(context, "Preparing or playing response audio", onSystemInterrupted = { reportSystemInterruption(token) }, onFinished = {
            finish(token)
        }) {
            try {
                withContext(Dispatchers.IO) {
                    target.parentFile?.listFiles()?.filter {
                        it != target && System.currentTimeMillis() - it.lastModified() > 24L * 60 * 60 * 1000
                    }?.forEach { it.deleteRecursively() }
                    check(target.mkdirs()) { "Could not create audio cache." }
                }
                val report: suspend (String) -> Unit = { value ->
                    withContext(Dispatchers.Main) { if (token == revision) stage = value }
                }
                report("Preparing selected neural voice")
                val output = File(target, "response.wav")
                NeuralNarration.playAndCacheReadAloud(context, plain, neuralVoice, playbackSpeed, output, report,
                    onProgress = { position, duration -> withContext(Dispatchers.Main.immediate) {
                        if (token == revision) { positionMs = position; durationMs = duration }
                    } },
                    onStarted = { withContext(Dispatchers.Main.immediate) {
                        if (token == revision) { streaming = true; preparing = false; playing = !streamPaused }
                    } },
                    isPaused = { streamPaused }, takeSeekMs = { pendingSeek.getAndSet(-1L).takeIf { it >= 0L } },
                    onWaveform = { levels -> withContext(Dispatchers.Main.immediate) { if (token == revision) waveform = levels } })
                val files = listOf(output)
                val ready = withContext(Dispatchers.IO) {
                    check(files.isNotEmpty() && files.sumOf { it.length() } <= 128L * 1024 * 1024)
                    files.map { file ->
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(file.absolutePath)
                            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                            check(duration > 0L) { "Audio duration is unavailable." }
                            PreparedSpeechPart(file, duration)
                        } finally { retriever.release() }
                    }
                }
                if (token != revision) return@launch
                val levels = withContext(Dispatchers.IO) {
                    SpeechWaveform.sample(ready.map { it.file to it.durationMs })
                }
                if (token != revision) return@launch
                parts = ready
                waveform = levels
                durationMs = ready.sumOf { it.durationMs }
                preparing = false
                if (!system) runCatching { au.datacube.app.notifications.LocalNotificationService(context)
                    .showAiReady("voice-" + target.name, "Kokoro audio is ready") }
                positionMs = durationMs
                streaming = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (token == revision) error = "Could not prepare or play this voice. Check Voice in Settings."
            }
        }
        scope.launch {
            delay(15_000L)
            if (token == revision && preparing && !streaming && active == id &&
                AuAudioPlayback.owns(job)) {
                play(id, answer, true, neuralVoice)
                notice = "Kokoro startup was slow · switched to Android voice"
            }
        }
    }

    private fun startDirect() {
        if (directTurns.isEmpty()) return
        AuReadAloudSessions.activate(this)
        if (directIndex >= directTurns.size) directIndex = 0
        val start = directIndex
        val token = ++revision
        error = null
        playing = true
        stage = "Playing"
        job = AuAudioPlayback.launch(context, "Reading response aloud", onSystemInterrupted = { reportSystemInterruption(token) }, onFinished = {
            if (token == revision) {
                playing = false
                stage = if (error != null) "Audio unavailable" else if (directIndex >= directTurns.size) "Completed" else "Paused"
            }
        }) {
            try {
                SmoothOfflineNarration.speakDialogue(context, directTurns.drop(start),
                    OfflineNarrationPreferences(context).speed,
                    onSpeaker = { index -> if (token == revision) directIndex = start + index },
                    onStage = {})
                if (token == revision) directIndex = directTurns.size
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (token == revision) error = "Android offline voice unavailable. Check Voice settings." }
        }
    }

    private fun reportSystemInterruption(token: Int) {
        if (token == revision) error = "Android audio interrupted or unavailable. Tap Play to retry."
    }

    private fun finish(token: Int) {
        if (token != revision) return
        playing = false
        preparing = false
        streaming = false
        streamPaused = false
        stage = if (error != null) "Audio unavailable" else if (parts.isEmpty()) "Preparation interrupted"
            else if (positionMs >= durationMs) "Completed" else "Paused"
        if (parts.isEmpty()) {
            val old = directory
            directory = null
            if (old != null) scope.launch(Dispatchers.IO) { old.deleteRecursively() }
        }
    }

    private suspend fun playCached(token: Int) {
        var start = 0L
        for (part in parts) {
            currentCoroutineContext().ensureActive()
            val end = start + part.durationMs
            if (positionMs >= end) { start = end; continue }
            val base = start
            val offset = (positionMs - base).coerceIn(0L, part.durationMs - 1)
            val player = MediaPlayer()
            try {
                val ready = CompletableDeferred<Unit>()
                val complete = CompletableDeferred<Unit>()
                player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                player.setOnPreparedListener { ready.complete(Unit) }
                player.setOnCompletionListener { complete.complete(Unit) }
                player.setOnErrorListener { _, _, _ ->
                    val failure = IllegalStateException("Audio playback failed")
                    ready.completeExceptionally(failure)
                    complete.completeExceptionally(failure)
                    true
                }
                player.setDataSource(part.file.absolutePath)
                player.prepareAsync()
                withTimeout(10_000) { ready.await() }
                if (offset > 0) {
                    val seek = CompletableDeferred<Unit>()
                    player.setOnSeekCompleteListener { seek.complete(Unit) }
                    player.seekTo(offset, MediaPlayer.SEEK_CLOSEST)
                    withTimeout(5_000) { seek.await() }
                }
                currentCoroutineContext().ensureActive()
                if (token != revision) return
                if (playbackSpeed != 1f) runCatching {
                    player.playbackParams = android.media.PlaybackParams().setSpeed(playbackSpeed).setPitch(1f)
                }
                player.start()
                playing = true
                stage = "Playing"
                while (!complete.isCompleted) {
                    delay(150)
                    if (token != revision) return
                    positionMs = (base + player.currentPosition.toLong()).coerceIn(base, end)
                }
                complete.await()
                positionMs = end
                start = end
            } finally { player.release() }
        }
        positionMs = durationMs
    }

    fun toggle() {
        if (streaming) {
            streamPaused = !streamPaused
            playing = !streamPaused
            stage = if (streamPaused) "Paused" else "Playing"
            return
        }
        if (directMode) {
            if (playing || job?.isActive == true) {
                revision++
                job?.cancel()
                playing = false
                stage = "Paused"
            } else startDirect()
            return
        }
        if (preparing || parts.isEmpty()) return
        if (playing || job?.isActive == true) {
            revision++
            job?.cancel()
            playing = false
            stage = "Paused"
        } else {
            if (positionMs >= durationMs) positionMs = 0
            resumeCached()
        }
    }

    private fun resumeCached() {
        if (parts.isEmpty()) return
        AuReadAloudSessions.activate(this)
        val token = ++revision
        error = null
        stage = "Opening audio"
        job = AuAudioPlayback.launch(context, "Playing response audio", onSystemInterrupted = { reportSystemInterruption(token) }, onFinished = { finish(token) }) {
            try { playCached(token) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (token == revision) error = "Could not replay saved audio." }
        }
    }

    fun seekTo(targetMs: Long) {
        if (streaming || preparing || parts.isEmpty()) return
        val resume = AuAudioPlayback.owns(job)
        revision++
        job?.cancel()
        playing = false
        positionMs = targetMs.coerceIn(0L, durationMs)
        stage = if (positionMs == durationMs) "Completed" else "Paused"
        if (resume && positionMs < durationMs) resumeCached()
    }
}

internal object AuReadAloudSessions {
    private val sessions = linkedMapOf<String, AuReadAloudState>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    fun create(context: Context): AuReadAloudState = AuReadAloudState(context.applicationContext, scope)
    fun attach(key: String, state: AuReadAloudState) {
        sessions.put(key, state)?.takeIf { it !== state }?.stop()
    }
    fun detach(key: String, state: AuReadAloudState) {
        if (sessions[key] === state) sessions.remove(key)
        state.stop()
    }
    fun activate(current: AuReadAloudState) {
        sessions.values.filter { it !== current && it.active != null }.forEach { it.stop() }
    }
    fun forget(key: String) { sessions.remove(key)?.stop() }
    fun stopAll() {
        sessions.values.forEach { it.stop() }
        sessions.clear()
    }
}

@Composable
internal fun rememberAuReadAloud(key: String): AuReadAloudState {
    val context = LocalContext.current.applicationContext
    val speech = remember(context, key) { AuReadAloudSessions.create(context) }
    DisposableEffect(key, speech) {
        AuReadAloudSessions.attach(key, speech)
        onDispose { AuReadAloudSessions.detach(key, speech) }
    }
    return speech
}

@Composable
internal fun AuReadAloudAction(speech: AuReadAloudState, id: Int, answer: String) {
    val context = LocalContext.current
    var choosing by remember(id, answer) { mutableStateOf(false) }
    var selected by remember(id, answer) { mutableStateOf("android") }
    val requestSpeech = rememberForegroundAudioRequest(speech, id, answer)
    IconButton(onClick = {
        if (speech.active == id && speech.canToggle) {
            if (speech.playing) speech.toggle() else requestSpeech { speech.toggle() }
        }
        else if (speech.active == id && speech.preparing) speech.stop()
        else if (OfflineNarrationPreferences(context).readAloudEngine == "ask" && speech.neuralAvailable) {
            selected = "android"; choosing = true
        } else requestSpeech { speech.playPreferred(id, answer) }
    }) {
        Icon(if (speech.active == id && speech.playing) Icons.Outlined.Pause else Icons.Outlined.VolumeUp,
            contentDescription = if (speech.active == id && speech.playing) "Pause read aloud" else "Read aloud",
            modifier = Modifier.size(20.dp))
    }
    if (choosing) {
        DataCubeDialog(onDismissRequest = { choosing = false }, title = { Text("Read aloud") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(Triple("kokoro", "Kokoro", "Natural local AI voice · prepares audio first"),
                        Triple("android", "Android", "Fast offline voice · streams real audio as it is prepared")).forEach { (engine, label, description) ->
                        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            color = if (selected == engine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (selected == engine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant) {
                            Row(Modifier.fillMaxWidth().selectable(selected = selected == engine, role = Role.RadioButton,
                                onClick = { selected = engine }).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selected == engine, onClick = null)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(label, style = MaterialTheme.typography.titleMedium)
                                    Text(description, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = {
                choosing = false
                requestSpeech {
                    if (selected == "kokoro" && speech.neuralAvailable) speech.playKokoro(id, answer)
                    else speech.playAndroid(id, answer)
                }
            }) { Text("Play") } }, dismissButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } })
    }
}

private fun timeLabel(ms: Long): String {
    val seconds = ms / 1000
    return "${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')
}

@Composable
internal fun AuReadAloudBar(speech: AuReadAloudState) {
    val requestSpeech = rememberForegroundAudioRequest(speech, "bar", speech.active)
    AnimatedVisibility(visible = speech.active != null) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    if (speech.playing) speech.toggle() else requestSpeech { speech.toggle() }
                }, enabled = speech.canToggle,
                    modifier = Modifier.size(44.dp)) {
                    Icon(if (speech.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = if (speech.playing) "Pause read aloud" else "Resume read aloud",
                        modifier = Modifier.size(22.dp))
                }
                key(speech.active) {
                    AuSpeechWaveform(speech.waveform, speech.positionMs, speech.durationMs,
                        enabled = speech.canSeek, modifier = Modifier.weight(1f),
                        onSeek = speech::seekPosition)
                }
            }
            if (speech.preparing || speech.streaming) Text(speech.stage,
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            speech.notice?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) }
            speech.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
internal fun AuVoiceSettings(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { OfflineNarrationPreferences(context) }
    val sample = rememberAuReadAloud("settings-voice-sample")
    DisposableEffect(sample) { onDispose { sample.stop() } }
    var engine by remember { mutableStateOf(prefs.readAloudEngine) }
    var voice by remember { mutableStateOf(prefs.neuralVoice) }
    val available = remember(context) { NeuralNarration.installed(context) }
    DataCubeDialog(onDismissRequest = onDismiss, title = { Text("Voice", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                sample.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                sample.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Text("Default read-aloud voice", style = MaterialTheme.typography.labelMedium)
                listOf("android" to "Android · quick offline voice",
                    "kokoro" to "Kokoro · local AI voice", "ask" to "Both · ask each time").forEach { (id, label) ->
                    val enabled = id != "kokoro" || available
                    Row(Modifier.fillMaxWidth().selectable(selected = engine == id, enabled = enabled, role = Role.RadioButton,
                        onClick = { engine = id; prefs.readAloudEngine = id }),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = engine == id, onClick = null, enabled = enabled, modifier = Modifier.padding(12.dp))
                        Text(label)
                    }
                }
                if (engine != "kokoro") {
                    var selected by remember { mutableStateOf(prefs.voiceName) }
                    val choices by produceState<List<android.speech.tts.Voice>?>(null, context) {
                        value = try { SmoothOfflineNarration.voiceChoices(context) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { emptyList() }
                    }
                    HorizontalDivider()
                    Text("Android voices", style = MaterialTheme.typography.titleMedium)
                    Text(when {
                        choices == null -> "Checking installed voices…"
                        choices.isNullOrEmpty() -> "No voices available. Check Android text-to-speech settings."
                        else -> "Installed offline voices, ranked by language, quality and speed."
                    }, style = MaterialTheme.typography.bodySmall)
                    val voices = choices.orEmpty()
                    val activeName = selected.takeIf { name -> voices.any { it.name == name } }
                        ?: voices.firstOrNull()?.name
                    var expandedAndroid by remember { mutableStateOf(false) }
                    if (voices.size > 5) TextButton(onClick = { expandedAndroid = !expandedAndroid }) {
                        Text(if (expandedAndroid) "Show fewer voices" else "Show all ${voices.size} Android voices")
                    }
                    voices.forEachIndexed { index, option ->
                        if (!expandedAndroid && index >= 5 && activeName != option.name) return@forEachIndexed
                        val checked = activeName == option.name
                        Row(Modifier.fillMaxWidth().selectable(selected = checked, role = Role.RadioButton,
                            onClick = { selected = option.name; prefs.voiceName = selected }),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = checked, onClick = null, modifier = Modifier.padding(12.dp))
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                Text("${option.locale.displayName} · ${index + 1}")
                                Text(option.name, style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            VoiceSample(sample, index, option.name, false) {
                                selected = option.name
                                prefs.voiceName = selected
                            }
                        }
                    }
                }
                if (available) {
                    HorizontalDivider()
                    Text("Kokoro voice", style = MaterialTheme.typography.labelMedium)
                    var expandedKokoro by remember { mutableStateOf(false) }
                    TextButton(onClick = { expandedKokoro = !expandedKokoro }) {
                        Text(if (expandedKokoro) "Show fewer voices" else "Show all ${NeuralNarration.presetVoices.size} Kokoro voices")
                    }
                    NeuralNarration.presetVoices.entries.forEachIndexed { index, (id, label) ->
                        if (!expandedKokoro && index >= 5 && voice != id) return@forEachIndexed
                        Row(Modifier.fillMaxWidth().selectable(selected = voice == id, role = Role.RadioButton,
                            onClick = { voice = id; prefs.neuralVoice = id }), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = voice == id, onClick = null, modifier = Modifier.padding(12.dp))
                            Text(label, Modifier.weight(1f))
                            VoiceSample(sample, -index - 1, label, true) {
                                voice = id
                                prefs.neuralVoice = id
                            }
                        }
                    }
                } else Text("Download Kokoro in Models to unlock natural local voices.", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}

@Composable
private fun VoiceSample(sample: AuReadAloudState, index: Int, name: String, neural: Boolean, select: () -> Unit) {
    val request = rememberForegroundAudioRequest(sample, index, name)
    val active = sample.active == index && (sample.playing || sample.preparing || sample.streaming)
    IconButton(onClick = {
        if (active) sample.stop() else request {
            sample.stop()
            select()
            val line = "What makes a good question? Sometimes it changes how we see the world."
            if (neural) sample.playKokoro(index, line) else sample.playAndroid(index, line)
        }
    }) {
        Icon(if (active) Icons.Outlined.Stop else Icons.Outlined.VolumeUp,
            if (active) "Stop sample" else "Select and hear $name")
    }
}
