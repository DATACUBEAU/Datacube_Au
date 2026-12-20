package au.datacube.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import au.datacube.app.data.rag.AuEffort
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import au.datacube.app.ui.common.AuComposer
import au.datacube.app.ui.theme.DataCubeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AuComposerUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun typingAtFiltersWithoutGivingUpTheEditor() {
        rule.setContent {
            var draft by remember { mutableStateOf("") }
            DataCubeTheme {
                AuComposer(draft, { draft = it }, {}, "Ask AU", true, true, visualsEnabled = true)
            }
        }
        val input = rule.onNodeWithTag("au-composer-input")
        input.performClick().performTextInput("Food 60, Travel 40 @")
        rule.onNodeWithText("Flowchart").assertExists()
        input.performTextInput("pi")
        rule.onNodeWithText("Flowchart").assertDoesNotExist()
        rule.onNodeWithText("Pie chart · source data").performClick()
        input.assertIsFocused().assertTextEquals("Food 60, Travel 40 @call:pie ")
        rule.onNodeWithTag("au-call-tag").performClick()
        input.assertIsFocused()
        rule.onNodeWithText("Flowchart").performScrollTo().performClick()
        input.assertIsFocused().assertTextEquals("Food 60, Travel 40 @call:flow ")
    }

    @Test fun unsupportedVoiceModelLeavesDraftAndTypingComposerIntact() {
        rule.setContent {
            var input by remember { mutableStateOf("Keep my draft") }
            DataCubeTheme {
                AuComposer(input, { input = it }, {}, "Ask AU", true, true,
                    voiceNote = au.datacube.app.ui.voice.VoiceNoteConfig(
                        ownerId = "test-owner", sessionId = "test-thread", enabled = true,
                        supportsAudio = false, onReady = { error("Unsupported model must not send audio") }
                    ))
            }
        }
        rule.onNodeWithContentDescription("Record a voice note").performClick()
        rule.onNodeWithTag("au-composer-input").assertExists()
        rule.onNodeWithTag("au-inline-voice-recorder").assertDoesNotExist()
        rule.onNodeWithText("Select an installed Gemma 4 E2B or E4B model to record voice notes.").assertExists()
        rule.onNodeWithText("Dismiss").performClick()
        rule.onNodeWithTag("au-composer-input").assertExists()
        rule.onNodeWithText("Keep my draft").assertExists()
    }

    @Test fun nativeComposerSendsTextOnlyAfterExplicitTap() {
        var sent = ""
        rule.setContent {
            var input by remember { mutableStateOf("") }
            DataCubeTheme {
                AuComposer(
                    value = input,
                    onValueChange = { input = it },
                    onSend = { sent = input },
                    placeholder = "Ask AU",
                    enabled = true,
                    sendEnabled = input.isNotBlank()
                )
            }
        }
        rule.onNodeWithTag("au-composer-input").performTextInput("Explain this document")
        rule.runOnIdle { assertEquals("", sent) }
        rule.onNodeWithContentDescription("Send to AU").performClick()
        rule.runOnIdle { assertEquals("Explain this document", sent) }
    }
    @Test fun callPickerOffersNativeVisualChoicesAndReturnsTheSelectedContract() {
        var selected = ""
        rule.setContent {
            DataCubeTheme {
                AuComposer(
                    value = "",
                    onValueChange = {},
                    onSend = {},
                    placeholder = "Ask AU",
                    enabled = true,
                    sendEnabled = false,
                    onCallVisual = { selected = it }
                )
            }
        }
        rule.onNodeWithTag("au-call-tag").assertExists().performClick()
        rule.onNodeWithText("Auto · let AU choose").performClick()
        rule.runOnIdle { assertEquals("auto", selected) }
        rule.onNodeWithTag("au-call-tag").performClick()
        rule.onNodeWithText("Motion simulation").performScrollTo().performClick()
        rule.runOnIdle { assertEquals("motion", selected) }
    }

    @Test fun callPickerDismissesAndDisablesWhenGenerationStarts() {
        var selected = ""
        var generating by mutableStateOf(false)
        rule.setContent {
            DataCubeTheme {
                AuComposer(
                    value = "Keep my draft",
                    onValueChange = {},
                    onSend = {},
                    placeholder = "Ask AU",
                    enabled = !generating,
                    sendEnabled = false,
                    onStop = if (generating) ({}) else null,
                    onCallVisual = { selected = it }
                )
            }
        }
        rule.onNodeWithTag("au-call-tag").performClick()
        rule.onNodeWithText("Auto · let AU choose").assertExists()
        rule.runOnIdle { generating = true }
        rule.onNodeWithTag("au-call-tag").assertIsNotEnabled()
        rule.onNodeWithText("Auto · let AU choose").assertDoesNotExist()
        rule.runOnIdle { assertEquals("", selected) }
        rule.runOnIdle { generating = false }
        rule.onNodeWithTag("au-call-tag").performClick()
        rule.onNodeWithText("Flowchart").performClick()
        rule.runOnIdle { assertEquals("flow", selected) }
    }

    @Test fun stopReplacesSendDuringGenerationEvenWhenInputDisabled() {
        var stops = 0
        var sends = 0
        rule.setContent {
            DataCubeTheme {
                androidx.compose.foundation.layout.Column {
                au.datacube.app.ui.common.AuWorkingStatus(stage = "Processing prompt", hasAnswer = true)
                AuComposer(
                    value = "",
                    onValueChange = {},
                    onSend = { sends++ },
                    placeholder = "Ask AU",
                    enabled = false,
                    sendEnabled = false,
                    onStop = { stops++ }
                )
                }
            }
        }
        rule.onNodeWithText("Stop").assertDoesNotExist()
        rule.onNodeWithContentDescription("Stop generating").performClick()
        rule.runOnIdle {
            assertEquals(1, stops)
            assertEquals(0, sends)
        }
    }
    @Test fun expansionAndResponseEffortAreInteractive() {
        var selected = AuEffort.BALANCED
        rule.setContent {
            var effort by remember { mutableStateOf(AuEffort.BALANCED) }
            var text by remember { mutableStateOf("") }
            DataCubeTheme {
                AuComposer(value = text, onValueChange = { text = it }, onSend = {},
                    placeholder = "Ask AU", enabled = true, sendEnabled = false,
                    effort = effort, onEffortChange = { effort = it; selected = it })
            }
        }
        rule.onNodeWithContentDescription("Expand composer").assertDoesNotExist()
        rule.onNodeWithTag("au-composer-input").performTextInput((1..10).joinToString("\n") { "Line $it" })
        rule.onNodeWithContentDescription("Expand composer").performClick()
        rule.onNodeWithContentDescription("Collapse composer").performClick()
        rule.onNodeWithContentDescription("Response effort: Balanced").performClick()
        rule.onNodeWithTag("au-effort-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        rule.onNodeWithText("Done").performClick()
        rule.runOnIdle { assertEquals(AuEffort.DEEP, selected) }
        rule.onNodeWithContentDescription("Response effort: Deep").assertExists()
    }

    @Test fun actionRowDoesNotShrinkUnderLongDraft() {
        rule.setContent {
            var input by remember { mutableStateOf("") }
            DataCubeTheme {
                Box(Modifier.fillMaxWidth().height(190.dp)) {
                    AuComposer(input, { input = it }, {}, "Ask AU", true, true, onEffortChange = {})
                }
            }
        }
        val row = rule.onNodeWithTag("au-composer-actions", useUnmergedTree = true)
        val initial = row.getBoundsInRoot().let { it.bottom - it.top }
        org.junit.Assert.assertTrue(kotlin.math.abs(initial.value - 48f) <= 1f)
        rule.onNodeWithTag("au-composer-input").performTextInput((1..15).joinToString("\n") { "A long draft line $it" })
        org.junit.Assert.assertTrue(kotlin.math.abs((row.getBoundsInRoot().let { it.bottom - it.top }).value - initial.value) <= 0.5f)
        rule.onNodeWithContentDescription("Expand composer").performClick()
        rule.onNodeWithContentDescription("Collapse composer").performClick()
        org.junit.Assert.assertTrue(kotlin.math.abs((row.getBoundsInRoot().let { it.bottom - it.top }).value - initial.value) <= 0.5f)
    }
}
