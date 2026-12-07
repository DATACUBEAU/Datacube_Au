package au.datacube.app

import android.os.ParcelFileDescriptor
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import au.datacube.app.data.LocalDocument
import au.datacube.app.data.LocalDocumentProcessing
import au.datacube.app.data.LocalJobStatus
import au.datacube.app.ui.documents.DocumentWorkspaceScreen
import au.datacube.app.ui.documents.DocumentsScreen
import au.datacube.app.ui.home.HomeScreen
import au.datacube.app.ui.theme.DataCubeTheme
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class MarketplaceScreenshotsTest {
    @get:Rule
    val compose = createComposeRule()

    private enum class Screen { HOME, DOCUMENTS, WORKSPACE }

    @Test
    fun captureEnglishStudyScreens() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("marketplaceScreenshots") == "1")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "The water cycle.txt")
        val sample = "Water evaporates from lakes and oceans. As water vapor cools, it condenses into droplets that form clouds."
        source.writeText(sample)
        try {
            val document = LocalDocument(
                id = "marketplace-water-cycle", name = source.name, extension = "txt",
                mimeType = "text/plain", sizeBytes = source.length(), privatePath = source.path,
                createdAtEpochMs = 1_700_000_000_000L
            )
            val documents = listOf(LocalDocumentProcessing(document, LocalJobStatus.COMPLETED, 1.0, null))
            val screen = mutableStateOf(Screen.HOME)
            compose.setContent {
                DataCubeTheme {
                    when (screen.value) {
                        Screen.HOME -> HomeScreen(
                            user = null, recentDocuments = documents, onImportDocument = {},
                            onNavigateToDocuments = { screen.value = Screen.DOCUMENTS },
                            onNavigateToGist = {}, onNavigateToChat = {},
                            onOpenDocument = { screen.value = Screen.WORKSPACE }, onNavigateSettings = {}
                        )
                        Screen.DOCUMENTS -> DocumentsScreen(
                            documents = documents, collections = emptyList(), onImport = {},
                            onNavigateHome = { screen.value = Screen.HOME }, onNavigateSettings = {},
                            onCreateCollection = { _, _ -> }, onOpenCollection = {}, onDeleteCollection = {},
                            onOpenDocument = { screen.value = Screen.WORKSPACE }, onDelete = {}
                        )
                        Screen.WORKSPACE -> DocumentWorkspaceScreen(
                            document = document, extractionStatus = LocalJobStatus.COMPLETED,
                            extractionProgress = 1.0, extractionError = null, textPreview = sample,
                            previewTruncated = false, previewLoading = false, previewError = null,
                            onBack = { screen.value = Screen.DOCUMENTS }
                        )
                    }
                }
            }
            capture("DataCube AU", "home")
            compose.runOnIdle { screen.value = Screen.DOCUMENTS }
            capture("Collections", "documents")
            compose.runOnIdle { screen.value = Screen.WORKSPACE }
            capture("Ask about this document", "workspace")
        } finally {
            source.delete()
        }
    }

    private fun capture(heading: String, name: String) {
        compose.onNodeWithText(heading).assertIsDisplayed()
        compose.waitForIdle()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        // Shell-owned files survive the instrumentation package's removal by Gradle.
        val path = "/data/local/tmp/datacube-listing-$name.png"
        fun shellOutput(command: String): String {
            val descriptor = automation.executeShellCommand(command)
            return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText().trim() }
        }
        shellOutput("rm -f $path")
        shellOutput("screencap -p $path")
        assertTrue("Missing emulator screenshot for $name", (shellOutput("stat -c %s $path").toLongOrNull() ?: 0L) > 0L)
    }
}
