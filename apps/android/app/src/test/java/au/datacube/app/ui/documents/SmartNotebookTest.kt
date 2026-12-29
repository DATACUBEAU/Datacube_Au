package au.datacube.app.ui.documents

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test

class SmartNotebookTest {
    private fun plan(pages: Int, depth: NoteDepth, compact: Boolean = false, dense: Boolean = false) = runBlocking {
        val file = File.createTempFile("study", ".txt")
        try {
            file.bufferedWriter().use { out ->
                for (page in 1..pages) {
                    out.appendLine("----- Page $page -----")
                    val line = if (dense) "An equation depends on a defined variable. " else "A short reading about the local community. "
                    out.appendLine(line.repeat(16))
                }
            }
            NotebookPlan.build(file, depth, compact, "")
        } finally { file.delete() }
    }

    @Test fun adaptive() {
        check(plan(1, NoteDepth.AUTO).groups.size == 1)
        val normal = plan(40, NoteDepth.AUTO)
        val dense = plan(40, NoteDepth.AUTO, dense = true)
        check(dense.groups.size > normal.groups.size)
        check(plan(40, NoteDepth.COMPREHENSIVE).groups.size > plan(40, NoteDepth.STANDARD).groups.size)
        check(plan(40, NoteDepth.EXAM, compact = true).groups.all { it.size in 1..4 })
    }

    @Test fun provenance() {
        val pages = plan(70, NoteDepth.COMPREHENSIVE)
        check(!pages.sampled)
        check(pages.groups.flatten().map { it.page }.distinct() == (1..70).toList())
        val book = plan(900, NoteDepth.COMPREHENSIVE, true)
        check(book.sampled && book.groups.size == NotebookPlan.LIMIT)
        check(book.groups.first().first().page == 1 && book.groups.last().last().page!! > 890)
    }

    @Test fun headings() = runBlocking {
        val file = File.createTempFile("study", ".txt")
        try {
            file.writeText("Chapter 1 Motion\nMotion is a change of position over time.\n" +
                "Chapter 2 Energy\nEnergy is the capacity to do work.")
            val groups = NotebookPlan.build(file, NoteDepth.AUTO, false, "").groups
            check(groups.size == 2 && groups.last().first().text.startsWith("Chapter 2"))
        } finally { file.delete() }
    }

    @Test fun continuation() {
        val first = "KEY TAKEAWAY: Choice matters.\nTOPIC: Scarcity\nResources are restricted."
        check(!NotebookPlan.complete(first))
        val merged = NotebookPlan.append(first, "Resources are restricted.\nSUMMARY: Choices have costs.")
        check(NotebookPlan.complete(merged))
        check(merged == NotebookPlan.append(first, "SUMMARY: Choices have costs."))
        check(!NotebookPlan.complete(merged.dropLast(1)))
        val chapter = NoteChapter(merged, listOf(3))
        val book = SmartNotebook(NoteDepth.EXAM, "", "local", true, 2, listOf(chapter), false)
        check(book.unfinished && !book.copy(chapters = listOf(chapter, chapter)).unfinished)
        check(NotebookPlan.prompt(book, listOf(SourceSnippet("Opportunity cost", 3))).contains("recall cue"))
    }
}
