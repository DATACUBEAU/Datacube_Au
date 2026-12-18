package au.datacube.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsNotEnabled
import au.datacube.app.data.rag.AuPresentationPlanner
import au.datacube.app.data.rag.AuPresentationRuntime
import au.datacube.app.ui.documents.AuPresentationCard
import au.datacube.app.ui.documents.AuPresentationSession
import au.datacube.app.ui.theme.DataCubeTheme
import org.junit.Rule
import org.junit.Test

class AuPresentationCardUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun movesThroughSavedSectionsAndShowsRealEvidence() {
        val plan = AuPresentationPlanner.plan("Source first.\n\nSource second.", sourceComplete = true)
        val results = plan.sections.map { AuPresentationRuntime.validate(it, "Explanation ${it.index}") }
        rule.setContent {
            DataCubeTheme {
                AuPresentationCard(AuPresentationSession.Snapshot("owner", "Document title",
                    "Chapter scope", plan, results, indexedScopePassages = 42))
            }
        }
        rule.onNodeWithText("Digest of 42 matched indexed passages; heading recognition and condensation may omit original details.").assertExists()
        rule.onNodeWithText("Explanation 1").assertExists()
        rule.onNodeWithTag("au-presentation-previous").assertIsNotEnabled()
        rule.onNodeWithTag("au-presentation-next").performClick()
        rule.onNodeWithText("Explanation 2").assertExists()
        rule.onNodeWithTag("au-presentation-next").assertIsNotEnabled()
        rule.onNodeWithText("Show section evidence").performClick()
        rule.onNodeWithText("Source second.").assertExists()
        rule.onNodeWithTag("au-presentation-previous").performClick()
        rule.onNodeWithText("Explanation 1").assertExists()
    }
}
