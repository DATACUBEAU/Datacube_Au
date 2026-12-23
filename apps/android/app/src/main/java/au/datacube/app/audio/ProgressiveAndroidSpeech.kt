package au.datacube.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import java.io.File
import kotlinx.coroutines.*

/** Real WAV segments, generated off the UI thread, played while later segments
 * render. All timeline values are measured audio milliseconds, not text counts. */
internal object ProgressiveAndroidSpeech {
    data class Part(val file: File, val durationMs: Long, val speaker: Int, val levels: List<Float>)
    internal fun combinedWave(parts: List<Part>, bins: Int = 64): List<Float> {
        val duration = parts.sumOf { it.durationMs }
        if (duration <= 0L || parts.all { it.levels.isEmpty() }) return emptyList()
        val result = FloatArray(bins)
        var base = 0L
        for (part in parts) {
            part.levels.forEachIndexed { index, level ->
                val start = base + part.durationMs * index / part.levels.size
                val end = base + part.durationMs * (index + 1) / part.levels.size
                val first = (start * bins / duration).toInt().coerceIn(0,bins-1)
                val last = ((end.coerceAtLeast(start+1)-1) * bins / duration).toInt().coerceIn(first,bins-1)
                for (bin in first..last) result[bin] = maxOf(result[bin],level)
            }
            base += part.durationMs
        }
        return result.toList()
    }

    suspend fun play(context: Context, turns: List<PodcastTurn>, speed: Float, directory: File,
        distinguishSpeakers: Boolean = false,
        isPaused: () -> Boolean, takeSeekMs: () -> Long?,
        onProgress: suspend (Long, Long) -> Unit,
        onWaveform: suspend (List<Float>) -> Unit,
        onBoundary: (Int, Long) -> Unit = { _, _ -> },
        onSpeaker: suspend (Int) -> Unit = {},
        onStage: suspend (String) -> Unit = {},
        onStarted: suspend () -> Unit = {}
    ): List<Part> = withContext(Dispatchers.Main.immediate) {
        coroutineScope {
            val parts = mutableListOf<Part>()
            var finished = false
            var total = 0L
            var position = 0L
            var started = false
            var stage = ""
            suspend fun report(value: String) { if (stage != value) { stage = value; onStage(value) } }
            val producer = launch(Dispatchers.IO) {
                check(directory.isDirectory || directory.mkdirs()) { "Cannot create audio cache." }
                SmoothOfflineNarration.speakDialogue(context, turns, speed, {}, {},
                    distinguishSpeakers = distinguishSpeakers, renderDirectory = directory,
                    onRendered = { file, speaker ->
                        val retriever = MediaMetadataRetriever()
                        val duration = try {
                            retriever.setDataSource(file.absolutePath)
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        } finally { retriever.release() }
                        check(duration > 0) { "Android voice returned empty audio." }
                        val part = Part(file, duration, speaker, SpeechWaveform.sample(listOf(file to duration),24))
                        withContext(Dispatchers.Main.immediate) {
                            if (parts.lastOrNull()?.speaker != speaker) onBoundary(speaker, total)
                            parts += part
                            total += duration
                            onWaveform(combinedWave(parts))
                            onProgress(position,total)
                        }
                    })
                withContext(Dispatchers.Main.immediate) { finished = true }
            }
            try {
                report("Preparing audio")
                while (true) {
                    currentCoroutineContext().ensureActive()
                    takeSeekMs()?.let { position = it.coerceIn(0L,total); onProgress(position,total) }
                    if (position >= total) {
                        if (finished) break
                        report("Preparing next audio segment")
                        delay(50)
                        continue
                    }
                    if (isPaused()) { report("Paused"); delay(50); continue }
                    var base = 0L
                    val part = parts.firstOrNull { candidate ->
                        if (position < base + candidate.durationMs) true
                        else { base += candidate.durationMs; false }
                    } ?: continue
                    val end = base + part.durationMs
                    val player = MediaPlayer()
                    try {
                        val ready = CompletableDeferred<Unit>()
                        val completed = CompletableDeferred<Unit>()
                        player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        player.setOnPreparedListener { ready.complete(Unit) }
                        player.setOnCompletionListener { completed.complete(Unit) }
                        player.setOnErrorListener { _,_,_ ->
                            val error = IllegalStateException("Android audio playback failed.")
                            ready.completeExceptionally(error); completed.completeExceptionally(error); true
                        }
                        withContext(Dispatchers.IO) { player.setDataSource(part.file.absolutePath) }
                        player.prepareAsync()
                        withTimeout(10_000L) { ready.await() }
                        val offset = (position-base).coerceIn(0L,part.durationMs-1)
                        if (offset > 0L) {
                            val seek = CompletableDeferred<Unit>()
                            player.setOnSeekCompleteListener { seek.complete(Unit) }
                            player.seekTo(offset,MediaPlayer.SEEK_CLOSEST)
                            withTimeout(5_000L) { seek.await() }
                        }
                        onSpeaker(part.speaker)
                        if (!started) { started = true; onStarted() }
                        var running = false
                        var jumped = false
                        var lastPosition = offset
                        var lastMovement = android.os.SystemClock.elapsedRealtime()
                        while (!completed.isCompleted) {
                            currentCoroutineContext().ensureActive()
                            val requested = takeSeekMs()
                            if (requested != null) {
                                position = requested.coerceIn(0L,total)
                                onProgress(position,total)
                                jumped = true
                                break
                            }
                            if (isPaused()) {
                                if (running) { player.pause(); running = false }
                                report("Paused")
                                lastMovement = android.os.SystemClock.elapsedRealtime()
                            } else {
                                if (!running) { player.start(); running = true; lastMovement = android.os.SystemClock.elapsedRealtime() }
                                report("Playing")
                            }
                            if (running) {
                                val played = player.currentPosition.toLong()
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (played != lastPosition) { lastPosition = played; lastMovement = now }
                                else check(now - lastMovement < 15_000L) { "Android audio stopped progressing. Retry playback or choose another offline voice." }
                                position = (base+played).coerceIn(base,end)
                                onProgress(position,total)
                            }
                            delay(100)
                        }
                        if (!jumped) {
                            completed.await()
                            position = end
                            onProgress(position,total)
                            if (turns.getOrNull(part.speaker)?.text?.endsWith("?") == true &&
                                part.speaker < turns.lastIndex) delay(700)
                        }
                    } finally { withContext(NonCancellable + Dispatchers.IO) { player.release() } }
                }
                producer.join()
                parts.toList()
            } finally { producer.cancelAndJoin() }
        }
    }
}
