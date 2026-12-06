package au.datacube.app.ui.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RecordedVoiceNote(val file: File, val durationSeconds: Int)

/** 16 kHz, mono, PCM16 WAV is accepted by LiteRT-LM multimodal audio models. */
internal object WavePcm {
    const val SAMPLE_RATE = 16_000
    const val CHANNELS = 1
    const val BYTES_PER_SAMPLE = 2
    const val MAX_SECONDS = 25
    const val MAX_AUDIO_BYTES = SAMPLE_RATE * CHANNELS * BYTES_PER_SAMPLE * MAX_SECONDS

    /** Android returns negative error codes for unsupported capture formats. */
    fun captureBufferBytes(minimum: Int): Int {
        check(minimum in 1..256_000) { "Device cannot capture the required audio format." }
        val bounded = maxOf(minimum, 4096)
        return (bounded + 1) and -2
    }

    fun header(dataBytes: Int): ByteArray {
        require(dataBytes in 0..MAX_AUDIO_BYTES)
        val bytes = ByteArray(44)
        fun ascii(offset: Int, value: String) =
            value.forEachIndexed { i, ch -> bytes[offset + i] = ch.code.toByte() }
        fun le(offset: Int, size: Int, value: Int) {
            for (i in 0 until size) bytes[offset + i] = (value ushr (i * 8)).toByte()
        }
        ascii(0, "RIFF")
        le(4, 4, 36 + dataBytes)
        ascii(8, "WAVE")
        ascii(12, "fmt ")
        le(16, 4, 16)
        le(20, 2, 1)
        le(22, 2, CHANNELS)
        le(24, 4, SAMPLE_RATE)
        le(28, 4, SAMPLE_RATE * CHANNELS * BYTES_PER_SAMPLE)
        le(32, 2, CHANNELS * BYTES_PER_SAMPLE)
        le(34, 2, 16)
        ascii(36, "data")
        le(40, 4, dataBytes)
        return bytes
    }
}

/**
 * Explicit user-controlled recording. Stores short WAV notes only in the
 * application's private files directory and never uploads microphone audio.
 * The owner ID is a document ID or authenticated Discs owner.
 */
class LocalVoiceNoteRecorder(context: Context, ownerId: String) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "voice-notes/$ownerId")
    private var track: AudioRecord? = null
    private var recordingJob: Job? = null
    private var partial: File? = null
    private val captureLock = Any()
    @Volatile var captureFailed = false
        private set
    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile var capturedBytes: Int = 0
        private set
    @Volatile var amplitude: Float = 0f
        private set
    val durationMillis: Int get() = (capturedBytes * 1000L / (WavePcm.SAMPLE_RATE * WavePcm.BYTES_PER_SAMPLE)).toInt()

    init { require(ownerId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) }

    fun start(scope: CoroutineScope) {
        check(track == null && recordingJob == null) { "Recording is already active." }
        check(ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) {
            "Microphone permission is required to record a voice note."
        }
        check(root.mkdirs() || root.isDirectory) { "Cannot create private voice-note storage." }
        val capacity = WavePcm.captureBufferBytes(AudioRecord.getMinBufferSize(
            WavePcm.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ))
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                WavePcm.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                capacity
            )
        } catch (denied: SecurityException) {
            error("Microphone access was revoked. Check app permissions and try again.")
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            error("Microphone initialization failed.")
        }
        val file = File(root, UUID.randomUUID().toString() + ".part")
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "Microphone did not enter recording state."
            }
        } catch (error: Exception) {
            recorder.release()
            throw error
        }
        capturedBytes = 0
        captureFailed = false
        amplitude = 0f
        paused = false
        partial = file
        track = recorder
        running = true
        recordingJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(capacity)
            try {
            val stream = synchronized(captureLock) {
                if (!running || partial != file) return@launch
                FileOutputStream(file)
            }
            stream.use { output ->
                while (running && capturedBytes < WavePcm.MAX_AUDIO_BYTES) {
                    currentCoroutineContext().ensureActive()
                    val read = synchronized(captureLock) {
                        if (!running || paused) 0 else {
                            val count = recorder.read(buffer, 0, minOf(buffer.size, 2048), AudioRecord.READ_NON_BLOCKING)
                            if (count > 0) {
                                val accepted = minOf(count, WavePcm.MAX_AUDIO_BYTES - capturedBytes) and -2
                                output.write(buffer, 0, accepted)
                                capturedBytes += accepted
                                var peak = 0
                                for (i in 0 until accepted step 2) {
                                    val sample = ((buffer[i].toInt() and 255) or (buffer[i + 1].toInt() shl 8)).toShort().toInt()
                                    peak = maxOf(peak, kotlin.math.abs(sample))
                                }
                                amplitude = (peak / 32768f).coerceIn(0f, 1f)
                            }
                            count
                        }
                    }
                    if (read < 0) { captureFailed = true; break }
                    if (read == 0) delay(30)
                }
            }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { captureFailed = true }
        }
    }

    fun pause() {
        synchronized(captureLock) {
            if (!running || paused) return
            if (track?.recordingState == AudioRecord.RECORDSTATE_RECORDING) track?.stop()
            paused = true
            amplitude = 0f
        }
    }

    fun resume() {
        synchronized(captureLock) {
            if (!running || !paused) return
            check(!captureFailed) { "Recording capture failed." }
            val recorder = checkNotNull(track) { "Microphone is no longer available." }
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "Microphone did not resume recording."
            }
            paused = false
        }
    }

    /** A private, disposable WAV snapshot; never sends or modifies the recording.
     * Keep ownership across dispatcher cancellation so a dropped result cannot
     * leave a preview WAV behind. */
    suspend fun pausedPreview(): RecordedVoiceNote? {
        var created: File? = null
        try {
            return withContext(Dispatchers.IO) {
                synchronized(captureLock) {
                    val source = partial ?: return@synchronized null
                    if (!paused || capturedBytes < WavePcm.SAMPLE_RATE * WavePcm.BYTES_PER_SAMPLE)
                        return@synchronized null
                    val bytes = capturedBytes
                    val output = File(root, UUID.randomUUID().toString() + "-preview.wav")
                    created = output
                    writeWave(source, output, bytes)
                    RecordedVoiceNote(output, (durationMillis / 1000).coerceAtLeast(1))
                }
            }
        } catch (failure: Throwable) {
            created?.delete()
            throw failure
        }
    }

    suspend fun finish(): RecordedVoiceNote? {
        var output: File? = null
        var claimed: File? = null
        try {
            return withContext(Dispatchers.IO) {
                val job = synchronized(captureLock) {
                    if (partial == null) return@withContext null
                    running = false
                    runCatching { track?.stop() }
                    recordingJob
                }
                job?.join()
                val source = synchronized(captureLock) {
                    val file = partial ?: return@withContext null
                    track?.release()
                    track = null
                    recordingJob = null
                    partial = null
                    claimed = file
                    file
                }
                val bytes = source.length().toInt()
                if (bytes !in (WavePcm.SAMPLE_RATE * WavePcm.BYTES_PER_SAMPLE)..WavePcm.MAX_AUDIO_BYTES ||
                    bytes % WavePcm.BYTES_PER_SAMPLE != 0) return@withContext null
                val destination = File(root, source.nameWithoutExtension + ".wav")
                output = destination
                writeWave(source, destination, bytes)
                RecordedVoiceNote(destination, bytes / (WavePcm.SAMPLE_RATE * WavePcm.BYTES_PER_SAMPLE))
            }
        } catch (failure: Throwable) {
            output?.delete()
            throw failure
        } finally { claimed?.delete() }
    }

    private fun writeWave(source: File, destination: File, bytes: Int) {
        FileOutputStream(destination).use { target ->
            target.write(WavePcm.header(bytes))
            FileInputStream(source).use { it.copyTo(target) }
        }
        require(destination.length() == bytes + 44L) { "Voice note could not be finalized." }
    }

    fun cancel() {
        synchronized(captureLock) {
            running = false
            runCatching { track?.stop() }
            runCatching { track?.release() }
            recordingJob?.cancel()
            track = null
            recordingJob = null
            partial?.delete()
            partial = null
        }
    }

    companion object {
        fun clearOwner(filesDir: File, ownerId: String) {
            require(ownerId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
            File(filesDir, "voice-notes/$ownerId").deleteRecursively()
        }
    }
}
