package au.datacube.app.ui.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WavePcmTest {
    @Test fun wavHeaderIncludesCorrectMonoPcmRateAndLength() {
        val samples = 16_000 * 2 * 2 // Two seconds of mono 16 kHz PCM16
        val header = WavePcm.header(samples)
        assertEquals(44, header.size)
        assertEquals("RIFF", String(header.copyOfRange(0, 4)))
        assertEquals("WAVE", String(header.copyOfRange(8, 12)))
        assertEquals("fmt ", String(header.copyOfRange(12, 16)))
        assertEquals("data", String(header.copyOfRange(36, 40)))
        val data = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(36 + samples, data.getInt(4))
        assertEquals(1, data.getShort(20).toInt()) // PCM format
        assertEquals(1, data.getShort(22).toInt()) // mono
        assertEquals(16_000, data.getInt(24))
        assertEquals(32_000, data.getInt(28))
        assertEquals(16, data.getShort(34).toInt()) // 16-bit
        assertEquals(samples, data.getInt(40))
    }

    @Test fun voiceSessionRejectsOtherAccountsThreadsAndDisposedRecorders() {
        val guard = VoiceNoteSessionGuard("owner-a", "thread-a")
        assertEquals(true, guard.matches("owner-a", "thread-a"))
        assertEquals(false, guard.matches("owner-b", "thread-a"))
        assertEquals(false, guard.matches("owner-a", "thread-b"))
        guard.invalidate()
        assertEquals(false, guard.matches("owner-a", "thread-a"))
        val replacement = VoiceNoteSessionGuard("owner-a", "thread-a")
        assertEquals(true, replacement.matches("owner-a", "thread-a"))
        assertEquals(false, guard.matches("owner-a", "thread-a"))
    }

    @Test fun captureBufferRejectsUnsupportedFormatsAndAlignsPcmFrames() {
        listOf(-3, -2, -1, 0, 256_001, Int.MAX_VALUE).forEach { minimum ->
            assertThrows(IllegalStateException::class.java) { WavePcm.captureBufferBytes(minimum) }
        }
        assertEquals(4096, WavePcm.captureBufferBytes(1))
        assertEquals(4096, WavePcm.captureBufferBytes(4096))
        assertEquals(4098, WavePcm.captureBufferBytes(4097))
        assertEquals(256_000, WavePcm.captureBufferBytes(255_999))
        assertEquals(256_000, WavePcm.captureBufferBytes(256_000))
    }

    @Test fun playbackWatchdogRejectsStallsAndResetsOnPositionChanges() {
        val watchdog = VoicePlaybackWatchdog(0, 1000L)
        assertEquals(true, watchdog.progressing(0, 15_999L))
        assertEquals(false, watchdog.progressing(0, 16_000L))
        assertEquals(true, watchdog.progressing(1200, 16_001L))
        assertEquals(true, watchdog.progressing(1200, 31_000L))
        assertEquals(false, watchdog.progressing(1200, 31_001L))
        assertEquals(true, watchdog.progressing(500, 31_002L))
        assertEquals(false, watchdog.progressing(500, 46_002L))
    }

    @Test fun rejectsAudioLargerThanConsentBound() {
        assertThrows(IllegalArgumentException::class.java) {
            WavePcm.header(WavePcm.MAX_AUDIO_BYTES + 1)
        }
    }
}
