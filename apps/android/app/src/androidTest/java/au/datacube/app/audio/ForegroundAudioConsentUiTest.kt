package au.datacube.app.audio

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import au.datacube.app.ui.common.rememberForegroundAudioRequest
import au.datacube.app.ui.theme.DataCubeTheme
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Uses the real Compose consent dialog and shared playback coordinator,
 * with silent cancellable fixture jobs instead of installed native voices. */
class ForegroundAudioConsentUiTest {
    @get:Rule val rule = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun cancelKeepsPodcastAndConfirmWaitsForItsCleanup() {
        lateinit var podcast: Job
        val paused = AtomicInteger(0)
        val podcastStarted = AtomicBoolean(false)
        val podcastCleaned = AtomicBoolean(false)
        val voiceStarted = AtomicBoolean(false)
        val overlapped = AtomicBoolean(false)
        val requests = AtomicInteger(0)
        try {
            rule.setContent {
                DataCubeTheme {
                    val request = rememberForegroundAudioRequest("thread-a")
                    TextButton(onClick = { request {
                        requests.incrementAndGet()
                        AuAudioPlayback.launch(context,"Voice fixture") {
                            if (!podcastCleaned.get()) overlapped.set(true)
                            voiceStarted.set(true)
                            awaitCancellation()
                        }
                    } }) { Text("Play voice fixture") }
                }
            }
            rule.runOnIdle {
                AuAudioPlayback.stop()
                podcast = AuAudioPlayback.launch(context,"Podcast fixture",
                    destination = au.datacube.app.notifications.TaskDestination.document("fixture-document", 4),
                    onPodcastInterrupted = { paused.incrementAndGet(); podcast.cancel() }) {
                    podcastStarted.set(true)
                    try { awaitCancellation() }
                    finally {
                        withContext(NonCancellable) { delay(80); podcastCleaned.set(true) }
                    }
                }
            }
            rule.waitUntil(timeoutMillis = 5_000) { podcastStarted.get() }
            rule.runOnIdle {
                assertEquals("document/fixture-document?tab=4",
                    au.datacube.app.work.AuBackgroundWork.labels().single { it.label == "Podcast fixture" }.destination)
            }
            rule.onNodeWithText("Play voice fixture").performClick()
            rule.onNodeWithText("Pause podcast?").assertExists()
            rule.onNodeWithText("Keep podcast playing").performClick()
            rule.runOnIdle {
                assertEquals(0,requests.get())
                assertEquals(0,paused.get())
                assertTrue(AuAudioPlayback.owns(podcast))
                val rejected = AuAudioPlayback.launch(context,"Unconfirmed fallback") {
                    overlapped.set(true)
                }
                assertTrue(rejected.isCancelled)
                assertTrue(AuAudioPlayback.owns(podcast))
            }
            rule.onNodeWithText("Play voice fixture").performClick()
            rule.onNodeWithText("Pause and play").performClick()
            rule.waitUntil(timeoutMillis = 5_000) { voiceStarted.get() }
            rule.runOnIdle {
                assertEquals(1,requests.get())
                assertEquals(1,paused.get())
                assertTrue(podcastCleaned.get())
                assertFalse(overlapped.get())
                assertTrue(podcast.isCancelled)
            }
        } finally { rule.runOnIdle { AuAudioPlayback.stop() } }
    }

    @Test fun anotherAndroidFocusOwnerInterruptsSpeechWithoutAutomaticRestart() {
        val started = AtomicBoolean(false)
        val interruptions = AtomicInteger(0)
        val starts = AtomicInteger(0)
        val manager = requireNotNull(context.getSystemService(AudioManager::class.java))
        val competitor = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(NativeSpeechFocus.speechAttributes())
            .setOnAudioFocusChangeListener { }
            .build()
        lateinit var speech: Job
        try {
            rule.setContent { DataCubeTheme { Text("Audio focus fixture") } }
            rule.runOnIdle {
                AuAudioPlayback.stop()
                speech = AuAudioPlayback.launch(context, "System speech fixture",
                    onSystemInterrupted = { interruptions.incrementAndGet() }) {
                    starts.incrementAndGet()
                    started.set(true)
                    awaitCancellation()
                }
            }
            rule.waitUntil(5_000) { started.get() }
            rule.runOnIdle {
                assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.requestAudioFocus(competitor))
            }
            rule.waitUntil(5_000) { speech.isCompleted && interruptions.get() == 1 }
            rule.runOnIdle {
                manager.abandonAudioFocusRequest(competitor)
                assertTrue(speech.isCancelled)
                assertFalse(AuAudioPlayback.owns(speech))
                assertEquals(1, starts.get())
            }
            rule.waitForIdle()
            assertEquals(1, starts.get())
        } finally {
            rule.runOnIdle {
                manager.abandonAudioFocusRequest(competitor)
                AuAudioPlayback.stop()
            }
        }
    }

    @Test fun changingThreadDiscardsPendingConsentAndStaleDialogCannotPauseNewPodcast() {
        val owner = mutableStateOf("thread-a")
        lateinit var first: Job
        lateinit var second: Job
        val firstPauses = AtomicInteger(0)
        val secondPauses = AtomicInteger(0)
        val requests = AtomicInteger(0)
        try {
            rule.setContent {
                DataCubeTheme {
                    val request = rememberForegroundAudioRequest(owner.value)
                    TextButton(onClick = { request { requests.incrementAndGet() } }) {
                        Text("Request voice")
                    }
                }
            }
            rule.runOnIdle {
                AuAudioPlayback.stop()
                first = AuAudioPlayback.launch(context,"First podcast fixture",
                    onPodcastInterrupted = { firstPauses.incrementAndGet(); first.cancel() }) { awaitCancellation() }
            }
            rule.onNodeWithText("Request voice").performClick()
            rule.onNodeWithText("Pause podcast?").assertExists()
            rule.runOnIdle { owner.value = "thread-b" }
            rule.onNodeWithText("Pause podcast?").assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(0,requests.get())
                assertTrue(AuAudioPlayback.owns(first))
            }
            rule.onNodeWithText("Request voice").performClick()
            rule.runOnIdle {
                second = AuAudioPlayback.launch(context,"Second podcast fixture",
                    onPodcastInterrupted = { secondPauses.incrementAndGet(); second.cancel() }) { awaitCancellation() }
            }
            rule.onNodeWithText("Pause and play").performClick()
            rule.onNodeWithText("Pause podcast?").assertExists()
            rule.runOnIdle {
                assertEquals(0,firstPauses.get())
                assertEquals(0,secondPauses.get())
                assertEquals(0,requests.get())
                assertTrue(AuAudioPlayback.owns(second))
            }
            rule.onNodeWithText("Keep podcast playing").performClick()
            rule.runOnIdle { assertTrue(AuAudioPlayback.owns(second)) }
        } finally { rule.runOnIdle { AuAudioPlayback.stop() } }
    }
}
