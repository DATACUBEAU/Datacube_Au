package au.datacube.app.ui.common

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import au.datacube.app.data.rag.AuPeopleParser
import au.datacube.app.ui.theme.DataCubeTheme
import org.junit.Rule
import org.junit.Test

class AuPeopleIllustrationUiTest {
    @get:Rule val rule=createComposeRule()

    @Test fun walkingFigureOffersUserControlledDemonstration() {
        val scene=AuPeopleParser.parse("Walking",listOf("PERSON | WALK | Walker | Illustrative gait."))!!
        rule.setContent { DataCubeTheme { AuPeopleIllustration(scene) } }
        rule.onNodeWithText("Play demonstration").assertIsDisplayed().performClick()
        rule.waitUntil(timeoutMillis=5000) {
            rule.onAllNodesWithText("Play demonstration").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Play demonstration").assertIsDisplayed()
    }

    @Test fun instructionalFigureCanExpandAndReturnToChat() {
        val scene=AuPeopleParser.parse("Learning interaction",listOf("PERSON | RAISE_HAND | Learner | Requests a turn."))!!
        rule.setContent { DataCubeTheme { AuDiagramInspector(scene.title) { AuPeopleIllustration(scene) } } }
        rule.onNodeWithText("Requests a turn.").assertIsDisplayed()
        rule.onNodeWithText("Expand diagram").performClick()
        rule.onNodeWithText("1.0×").assertIsDisplayed()
        rule.onNodeWithText("+").performClick()
        rule.onNodeWithText("1.5×").assertIsDisplayed()
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("Requests a turn.").assertIsDisplayed()
    }
}
