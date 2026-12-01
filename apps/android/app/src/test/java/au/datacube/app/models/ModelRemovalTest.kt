package au.datacube.app.models

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ModelRemovalTest {
    @Test fun deletionPreservesOtherModelsBackupsAndDocuments() {
        val root = java.nio.file.Files.createTempDirectory("au-model-remove").toFile()
        try {
            val model = File(root,"models/installed/qwen3-0.6b-litert").apply { mkdirs() }
            File(model,"weights").writeText("sample")
            val other = File(root,"models/installed/gemma-4-e2b").apply { mkdirs() }
            File(other,"weights").writeText("other")
            val backup = File(root,"backup.zip").apply { writeText("portable backup") }
            val doc = File(root,"document.txt").apply { writeText("user document") }
            assertTrue(ModelRemoval.removeInstalledDirectory(root,"qwen3-0.6b-litert"))
            assertFalse(model.exists())
            assertTrue(other.exists())
            assertEquals("portable backup",backup.readText())
            assertEquals("user document",doc.readText())
            assertThrows(IllegalArgumentException::class.java) { ModelRemoval.removeInstalledDirectory(root,"../backup.zip") }
        } finally { root.deleteRecursively() }
    }
}
