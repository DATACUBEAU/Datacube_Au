package au.datacube.app.audio

import android.media.AudioManager
import org.junit.Assert.*
import org.junit.Test

class NativeSpeechFocusTest {
    @Test fun speechStopsOnEveryFocusLossRatherThanTalkingOverOtherApps() {
        assertTrue(NativeSpeechFocus.interruptsSpeech(AudioManager.AUDIOFOCUS_LOSS))
        assertTrue(NativeSpeechFocus.interruptsSpeech(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT))
        assertTrue(NativeSpeechFocus.interruptsSpeech(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK))
        assertFalse(NativeSpeechFocus.interruptsSpeech(AudioManager.AUDIOFOCUS_GAIN))
        assertFalse(NativeSpeechFocus.interruptsSpeech(0))
    }
}
