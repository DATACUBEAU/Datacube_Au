package au.datacube.app.ui.chat

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GistImageMessagePreviewTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tappingSentImageOpensAndDismissesCenteredPreview() {
        val bytes = ByteArrayOutputStream().use { output ->
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
                compress(Bitmap.CompressFormat.JPEG, 85, output)
                recycle()
            }
            output.toByteArray()
        }

        composeRule.setContent {
            MaterialTheme {
                GistImageMessagePreview(bytes, Modifier.size(180.dp))
            }
        }

        composeRule.onNodeWithContentDescription("Attached image")
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithContentDescription("Expanded attached image").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close image preview").performClick()
        composeRule.onAllNodesWithContentDescription("Expanded attached image").assertCountEquals(0)
    }
}
