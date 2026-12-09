package au.datacube.app.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/** One Android focus lease per shared AU speech task. All lifecycle calls run on Main. */
internal class NativeSpeechFocus(private val context: Context, private val onInterrupted: () -> Unit) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var active = false
    private var registered = false
    private var requested = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) interrupt()
        }
    }
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(speechAttributes())
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change ->
            if (interruptsSpeech(change)) interrupt()
        }, Handler(Looper.getMainLooper()))
        .build()

    fun acquire(): Boolean {
        check(!requested && !registered)
        val audio = manager ?: return false
        try {
            ContextCompat.registerReceiver(context, receiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
            requested = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            active = requested
            return active
        } catch (_: RuntimeException) {
            close()
            return false
        }
    }

    private fun interrupt() {
        if (!active) return
        active = false
        onInterrupted()
    }

    fun close() {
        active = false // Ignore queued callbacks belonging to this old lease.
        if (requested) {
            requested = false
            runCatching { manager?.abandonAudioFocusRequest(request) }
        }
        if (registered) {
            registered = false
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    companion object {
        fun speechAttributes(): AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        internal fun interruptsSpeech(change: Int): Boolean = when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> true
            else -> false
        }
    }
}
