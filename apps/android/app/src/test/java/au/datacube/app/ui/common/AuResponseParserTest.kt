package au.datacube.app.ui.common

import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuResponseParserTest {
    @Test fun titlelessFlowchartRendersInsteadOfExposingProtocol() {
        val raw = "[FLOW]\nStart: Dart calls a platform channel [1].\nNative handler executes the requested method [2].\nReturn the result to Flutter [1].\n[/FLOW]"
        val clean = au.datacube.app.data.rag.ModelOutputCleaner.streamingVisible(raw,2,final=true)
        val flow = AuResponseParser.parse(clean).single() as AuResponseBlock.Flow
        assertEquals("Process",flow.title)
        assertEquals(3,flow.steps.size)
        assertTrue(flow.steps.first().contains("Dart"))
    }

    @Test fun arithmeticBlockShowsIndependentResultNotFalseModelClaim() {
        val raw="[CALC] Check\n6*7 | 43\n[/CALC]"
        val result=AuResponseParser.parse(raw).single() as AuResponseBlock.Calculation
        assertFalse(result.checks.single().agrees)
        assertEquals("42",result.checks.single().let { it.display(it.calculated) })
        assertTrue(AuSpokenResponse.format(raw).contains("disagrees"))
        assertTrue(AuResponseParser.parse("[CALC] Check\n1/0 | 1\n[/CALC]").none { it is AuResponseBlock.Calculation })
    }

    @Test fun repairsVisualTagCasingAndBlankRowsWithoutChangingNumbers() {
        val raw="Explanation.\n[plot] Position\nAXES | Time | Position\n\n0 | -3.25\n\n1 | 2.75\n[/plot]\nAfter."
        val cleaned=au.datacube.app.data.rag.ModelOutputCleaner.streamingVisible(raw,0,final=true)
        val blocks=AuResponseParser.parse(cleaned)
        val plot=(blocks[1] as AuResponseBlock.NumericPlot).data
        assertEquals(listOf(-3.25,2.75),plot.series.map { it.y })
        assertTrue(blocks.last() is AuResponseBlock.Prose)
        assertFalse(au.datacube.app.data.rag.ModelOutputCleaner.streamingVisible(raw.substringBefore("[/plot]"),0).contains("-3.25"))
        val invalid=raw.replace("1 | 2.75","1 | NaN")
        assertTrue(AuResponseParser.parse(au.datacube.app.data.rag.ModelOutputCleaner.streamingVisible(invalid,0,final=true)).none { it is AuResponseBlock.NumericPlot })
    }

    @Test fun peopleIllustrationsAreValidatedAndHiddenUntilComplete() {
        val text="[PEOPLE] Communication\nPERSON | RAISE_HAND | Learner | Requests a turn.\nPERSON | POINT | Teacher | Directs attention.\n[/PEOPLE]"
        val cleaner=au.datacube.app.data.rag.ModelOutputCleaner
        assertFalse(cleaner.streamingVisible(text.substringBefore("[/PEOPLE]"),0).contains("PERSON"))
        val scene=(AuResponseParser.parse(cleaner.streamingVisible(text,0,final=true)).single() as AuResponseBlock.People).scene
        assertEquals(2,scene.figures.size)
        assertTrue(AuSpokenResponse.format(text).contains("Requests a turn."))
        assertFalse(AuSpokenResponse.format(text).contains("PERSON"))
        assertNull(au.datacube.app.data.rag.AuPeopleParser.parse("Invalid",listOf("PERSON | FLY | Learner | Example")))
        assertTrue(AuResponseParser.parse("PERSON | WALK | Example | Text").isEmpty())
    }

    @Test fun generalizedVisualsRenderOnlyWhenComplete() {
        val raw = "Explanation.\n[MAP] Relationships\nNODE | a | Source\nNODE | b | Target\nEDGE | a | b | sends\n[/MAP]"
        val cleaned=au.datacube.app.data.rag.ModelOutputCleaner
        assertFalse(cleaned.streamingVisible(raw.substringBefore("[/MAP]"),0).contains("NODE"))
        assertTrue(AuResponseParser.parse(cleaned.streamingVisible(raw,0,final=true)).last() is AuResponseBlock.RelationshipMap)
        assertTrue(AuSpokenResponse.format(raw).contains("sends"))
        val plot="[PLOT] Position\nAXES | Time | Position\n0 | -3\n1 | 2\n[/PLOT]"
        assertTrue(AuResponseParser.parse(plot).single() is AuResponseBlock.NumericPlot)
        assertTrue(AuResponseParser.parse("[SIM] quadratic").single() is AuResponseBlock.Simulation)
        assertFalse(cleaned.streamingVisible("[SIM] quad",0).contains("quad"))
        assertFalse(AuResponseParser.parse("NODE | a | Source").any { it is AuResponseBlock.Prose })
    }

    @Test fun scienceDirectiveIsRenderedAndNotExposedAsText() {
        val raw = "Explanation.\n[SCIENCE] plant-cell"
        val rendered = AuResponseParser.parse(raw)
        assertTrue(rendered.last() is AuResponseBlock.Science)
        assertTrue(AuSpokenResponse.format(raw).contains("chloroplasts"))
        assertFalse(AuSpokenResponse.format(raw).contains("[SCIENCE]"))
        assertTrue(AuResponseParser.parse("[SCIENCE] unknown").none { it is AuResponseBlock.Science })
        assertFalse(au.datacube.app.data.rag.ModelOutputCleaner.streamingVisible("Explanation.\n[SCIENCE] plant",0).contains("plant"))
        assertTrue(au.datacube.app.data.rag.ModelOutputCleaner.streamingVisible(raw,0,final=true).contains("[SCIENCE] plant-cell"))
    }

    @Test fun visualFencesDoNotExposeCommandsAndLiteralCodeRemainsCode() {
        val fence = "\u0060\u0060\u0060"
        val raw = "Explanation.\n" + fence + "diagram\n[SKETCH] Circle\nALT | A circle\nCIRCLE | 50 | 50 | 20\n[/SKETCH]"
        val cleaner = au.datacube.app.data.rag.ModelOutputCleaner
        assertFalse(cleaner.streamingVisible(raw,0).contains("CIRCLE"))
        val blocks=AuResponseParser.parse(cleaner.streamingVisible(raw+"\n"+fence,0,final=true))
        assertTrue(blocks.last() is AuResponseBlock.Sketch)
        val literal=fence+"kotlin\nval example = \"[SCIENCE] plant-cell\"\n"+fence
        assertEquals(literal,cleaner.streamingVisible(literal,0,final=true))
        assertTrue(AuResponseParser.parse("Text\nCIRCLE | 50 | 50 | 20\nAfter").none { it is AuResponseBlock.Prose && it.text.contains("CIRCLE") })
    }

    @Test fun treeUsesExplicitParentsAndNarratesRelationships() {
        val raw = "[TREE] Motion\n1 | 0 | Motion |\n2 | 1 | Velocity | described by\n3 | 1 | Acceleration | changes with\n4 | 2 | Speed | magnitude of\n[/TREE]"
        val tree = (AuResponseParser.parse(raw).single() as AuResponseBlock.Tree).scene
        assertEquals(listOf(0, 1, 1, 2), tree.nodes.map { it.parent })
        assertEquals(listOf(0, 1, 1, 2), tree.nodes.map { it.depth })
        assertTrue(AuSpokenResponse.format(raw).contains("described by"))
        assertTrue(AuSpokenResponse.format(raw).contains("Speed"))
        assertFalse(au.datacube.app.data.rag.ModelOutputCleaner.streamingVisible(raw.substringBefore("[/TREE]"), 0).contains("Velocity"))
        assertTrue(AuResponseParser.parse(raw.substringBefore("[/TREE]")).none { it is AuResponseBlock.Tree })
    }

    @Test fun treeRejectsMissingParentsDuplicatesAndExcessiveDepth() {
        val root = "1 | 0 | Root |"
        assertEquals(null, AuTreeParser.parse("Tree", listOf(root, "2 | 9 | Child | includes")))
        assertEquals(null, AuTreeParser.parse("Tree", listOf(root, "1 | 1 | Child | includes")))
        assertEquals(null, AuTreeParser.parse("Tree", listOf(root, "2 | 1 | Root | includes")))
        assertEquals(null, AuTreeParser.parse("Tree", listOf(root, "2 | 1 | A | includes", "3 | 2 | B | includes", "4 | 3 | C | includes", "5 | 4 | D | includes")))
        val malformed = AuResponseParser.parse("[TREE] Test\n" + root + "\n2 | 9 | Child | includes\n[/TREE]\nAfter")
        assertTrue(malformed.none { it is AuResponseBlock.Tree })
        assertTrue(malformed.any { it is AuResponseBlock.Prose && it.text == "After" })
    }

    @Test fun incrementalParsingMatchesFullParserAcrossProseVisualAndFallback() {
        val parser = AuIncrementalResponseParser()
        val snapshots = listOf(
            "Intro",
            "Introduction.\n\n##Heading\n",
            "Introduction.\n\n##Heading\n[FLOW] Cycle\nA",
            "Introduction.\n\n##Heading\n[FLOW] Cycle\nA\nB\n[/FLOW]\nSummary.",
            "Replacement answer.\n\n1) First\n2) Second",
            "Replacement answer.\n\n| Name | Value |\n| --- | --- |\n| A | 1 |"
        )
        snapshots.forEach { answer ->
            assertEquals(AuResponseParser.parse(answer), parser.parse(answer))
        }
    }

    @Test fun malformedVisualCommandsAreNotDisplayedAsProse() {
        val raw = "Introduction.\n[SKETCH] Cell\nSCRIPT | arbitrary\n[/SKETCH]\nConclusion."
        val blocks = AuResponseParser.parse(raw)
        assertTrue(blocks.none { it is AuResponseBlock.Prose && it.text.contains("SCRIPT") })
        assertTrue(blocks.any { it is AuResponseBlock.Prose && it.text == "Conclusion." })
    }

    @Test fun numberedItemsAndCompactHeadingAreNormalized() {
        val blocks = AuResponseParser.parse("##Heading\n1) First\n+ Second")
        assertEquals(2, (blocks[0] as AuResponseBlock.Prose).heading)
        assertEquals("1. ", (blocks[1] as AuResponseBlock.Prose).prefix)
        assertEquals("• ", (blocks[2] as AuResponseBlock.Prose).prefix)
    }

    @Test fun legacyDiagramCommandsRenderInsteadOfLeakingIntoProse() {
        val raw = "[DIAGRAM] Widget tree | Parent and child |\nLINE | 10 | 10 | 50 | 50 |\nLABEL | 10 | 10 | Root |\n[/DIAGRAM]"
        val blocks = AuResponseParser.parse(raw)
        assertEquals(1, blocks.size)
        assertTrue(blocks.single() is AuResponseBlock.Sketch)
    }

    @Test fun rendersStructuredResponsesAndKeepsActualStatusText() {
        val blocks = AuResponseParser.parse(
            "# Results\n| Check | Status |\n| --- | --- |\n| Backup | Verified |\n" +
                "| Test | Pending |\n[ERROR] Archive is missing\n- Review the folder."
        )
        assertEquals(4, blocks.size)
        assertEquals(1, (blocks[0] as AuResponseBlock.Prose).heading)
        val table = blocks[1] as AuResponseBlock.Table
        assertEquals(listOf("Check", "Status"), table.headers)
        assertEquals(listOf("Backup", "Verified"), table.rows.first())
        assertEquals("ERROR", (blocks[2] as AuResponseBlock.Status).kind)
        assertEquals("• ", (blocks[3] as AuResponseBlock.Prose).prefix)
    }

    @Test fun malformedTablesAndUnfinishedCodeRemainReadable() {
        val plain = AuResponseParser.parse("A | B\nNot a separator")
        assertTrue(plain.all { it is AuResponseBlock.Prose })
        val code = AuResponseParser.parse("\u0060\u0060\u0060kotlin\nval x = 1")
        assertEquals("val x = 1", (code.single() as AuResponseBlock.Code).text)
    }
    @Test fun completeBarChartRendersAndNarratesExactValues() {
        val raw = "[BAR] Downloads (count)\nA | 12\nB | 4.5\n[/BAR]"
        val chart = AuResponseParser.parse(raw).single() as AuResponseBlock.BarChart
        assertEquals(listOf("A" to 12.0, "B" to 4.5), chart.rows)
        assertTrue(AuSpokenResponse.format(raw).contains("B: 4.5"))
    }

    @Test fun malformedBarChartDoesNotBecomeAVisual() {
        listOf("[BAR] Chart\nA | NaN\nB | 2\n[/BAR]",
            "[BAR] Chart\nA | -1\nB | 2\n[/BAR]",
            "[BAR] Chart\nA | 1\nA | 2\n[/BAR]",
            "[BAR] Chart\nA | 1\nB | 2").forEach { raw ->
            assertTrue(AuResponseParser.parse(raw).none { it is AuResponseBlock.BarChart })
        }
    }
    @Test fun groupedWorkflowPreservesStageCardsAndSpokenDescriptions() {
        val raw = "[WORKFLOW] Reward pipeline\nProvider :: Verified callback\n30 min :: Podcast | +10 :: Images | +10 :: Voice\nLedger\n[/WORKFLOW]"
        val workflow = AuResponseParser.parse(raw).single() as AuResponseBlock.Workflow
        assertEquals(listOf(1, 3, 1), workflow.stages.map { it.size })
        assertEquals("+10", workflow.stages[1][1].title)
        assertEquals("Images", workflow.stages[1][1].detail)
        assertTrue(AuSpokenResponse.format(raw).contains("30 min: Podcast"))
    }

    @Test fun invalidOrUnfinishedWorkflowDoesNotRender() {
        listOf("[WORKFLOW] Test\nA\nB", "[WORKFLOW] Test\nA | B | C | D\nE\n[/WORKFLOW]",
            "[WORKFLOW] Test\nA | \nB\n[/WORKFLOW]").forEach { raw ->
            assertTrue(AuResponseParser.parse(raw).none { it is AuResponseBlock.Workflow })
        }
    }

    @Test fun onlyAllowedSchematicRendersAndNarrates() {
        assertEquals(AuResponseBlock.ProjectileIllustration,AuResponseParser.parse("[DIAGRAM] projectile").single())
        assertTrue(AuSpokenResponse.format("[DIAGRAM] projectile").contains("not to scale"))
        assertTrue(AuResponseParser.parse("[DIAGRAM] arbitrary code").none { it == AuResponseBlock.ProjectileIllustration })
    }

    @Test fun nativeSketchSupportsDifferentSubjectsAndNarration() {
        val raw = "[SKETCH] Plant cell\nALT | A cell wall surrounds the cell and its nucleus.\nRECT | 10 | 10 | 90 | 90\nCIRCLE | 50 | 50 | 15\nLABEL | 50 | 65 | Nucleus\n[/SKETCH]"
        val scene = (AuResponseParser.parse(raw).single() as AuResponseBlock.Sketch).scene
        assertEquals(3,scene.commands.size)
        assertTrue(AuSpokenResponse.format(raw).contains("cell wall"))
        assertTrue(AuResponseParser.parse(raw.replace("50 | 50 | 15","500 | 50 | 15")).none { it is AuResponseBlock.Sketch })
        assertTrue(AuResponseParser.parse(raw.replace("RECT | 10 | 10 | 90 | 90","SCRIPT | arbitrary")).none { it is AuResponseBlock.Sketch })
        assertTrue(AuResponseParser.parse(raw.substringBefore("[/SKETCH]")).none { it is AuResponseBlock.Sketch })
    }

    @Test fun formulaCardKeepsSymbolsAndNarration() {
        val raw = "[FORMULA] Newton's second law\nF = m × a\nF | net force in newtons\nm | mass in kilograms\na | acceleration\n[/FORMULA]"
        val block = AuResponseParser.parse(raw).single() as AuResponseBlock.Formula
        assertEquals("F = m × a",block.equation)
        assertEquals(3,block.symbols.size)
        assertTrue(AuSpokenResponse.format(raw).contains("F means net force in newtons"))
        assertTrue(AuResponseParser.parse(raw.substringBefore("[/FORMULA]")).none { it is AuResponseBlock.Formula })
    }

    @Test fun guidedStepsRetainNestedIllustrationAndNarration() {
        val raw="[STEPS] Learn motion\n[STEP] Start\nA ball moves forward.\n[STEP] Gravity\n[DIAGRAM] projectile\n[/STEPS]"
        val deck=AuResponseParser.parse(raw).single() as AuResponseBlock.Steps
        assertEquals(2,deck.pages.size)
        assertTrue(AuResponseParser.parse(deck.pages[1].body).contains(AuResponseBlock.ProjectileIllustration))
        assertTrue(AuSpokenResponse.format(raw).contains("Step 2. Gravity"))
        assertTrue(AuResponseParser.parse(raw.substringBefore("[/STEPS]")).none { it is AuResponseBlock.Steps })
    }

    @Test fun nestedStepDecksAreNotAcceptedAsOuterDecks() {
        val raw="[STEPS] Outer\n[STEP] A\n[STEPS] Inner\n[STEP] X\nOne\n[STEP] Y\nTwo\n[/STEPS]\n[STEP] B\nThree\n[/STEPS]"
        assertFalse(AuResponseParser.parse(raw).any { it is AuResponseBlock.Steps && it.title=="Outer" })
    }

    @Test fun parallelLinesPreserveDirectionAndSpokenDescription() {
        val raw = "[SKETCH] Parallel lines\nALT | Two distinct lines have the same direction and never meet.\nLINE | 12 | 70 | 72 | 30\nLINE | 24 | 88 | 84 | 48\n[/SKETCH]"
        val scene = (AuResponseParser.parse(raw).single() as AuResponseBlock.Sketch).scene
        val lines = scene.commands.filter { it.kind == "LINE" }.map { it.coordinates }
        assertEquals(2, lines.size)
        assertEquals(lines[0][2] - lines[0][0], lines[1][2] - lines[1][0])
        assertEquals(lines[0][3] - lines[0][1], lines[1][3] - lines[1][1])
        assertTrue(lines[0][0] != lines[1][0])
        assertTrue(AuSpokenResponse.format(raw).contains("never meet"))
    }
}
