package au.datacube.app.ui.common

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import au.datacube.app.ui.theme.DataCubeTheme
import au.datacube.app.ui.documents.GeneratedStudySection
import au.datacube.app.ui.documents.NoteSheet
import org.junit.Rule
import org.junit.Test

class DiagramViewportUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun branchOpensItsExplanation() {
        val notes = listOf(
            GeneratedStudySection("Key takeaway", "A free event can still cost you wages."),
            GeneratedStudySection("Opportunity cost", "The best alternative you give up."),
            GeneratedStudySection("Example", "An evening shift.\nThe shift pays six thousand naira.")
        )
        rule.setContent {
            DataCubeTheme { Column { NoteSheet(notes, "Opportunity cost", true, null) } }
        }
        rule.onNodeWithText("Example").performClick()
        rule.onNodeWithText("The shift pays six thousand naira.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithText("Done").assertDoesNotExist()
    }

    @Test fun pinchAndReturnToOverview() {
        rule.setContent {
            DataCubeTheme {
                DiagramViewport(600.dp, Modifier.size(300.dp).testTag("paper")) {
                    Box(Modifier.fillMaxWidth().height(200.dp)) { Text("Concepts") }
                }
            }
        }
        rule.onNodeWithText("1.0×").assertIsDisplayed()
        rule.onNodeWithTag("paper").performTouchInput {
            val delta = Offset(width * .10f, 0f)
            pinch(center - delta, center + delta, center - delta * 3f, center + delta * 3f)
        }
        rule.onNodeWithText("1.0×").assertDoesNotExist()
        rule.onNodeWithText("Fit").performClick()
        rule.onNodeWithText("1.0×").assertIsDisplayed()
        rule.onNodeWithContentDescription("Zoom in").performClick()
        rule.onNodeWithText("1.5×").assertIsDisplayed()
    }
}
