package au.datacube.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastDialogueTest {
    @Test fun parsesTwoRolesWithDistinctKokoroVoices() {
        val raw = """
            HOST: Today we're exploring cross-platform app development.
            GUIDE: Flutter provides a way to create applications for different devices.
            HOST: What is the role of widgets in that architecture?
            GUIDE: Widgets describe the visual interface and how elements are composed.
            HOST: Can you give me one practical takeaway?
            GUIDE: Build a small interface with reusable components before adding complexity.
        """.trimIndent()
        val parsed = PodcastDialogue.parse(raw)
        assertEquals(6, parsed.size)
        assertEquals(PodcastSpeaker.HOST, parsed[0].speaker)
        assertEquals(PodcastSpeaker.GUIDE, parsed[1].speaker)
        assertEquals("af_heart", PodcastDialogue.voiceFor(parsed[0].speaker))
        assertEquals("am_adam", PodcastDialogue.voiceFor(parsed[1].speaker))
    }

    @Test fun restoresValidDialoguesWithoutSilentlyDroppingTurns() {
        val valid = PodcastDialogue.parse("""
            HOST: What is storage?
            GUIDE: It holds data.
            HOST: Why is it useful?
            GUIDE: It preserves information across restarts.
        """.trimIndent())
        assertEquals(valid, PodcastDialogue.restore(valid))
        assertTrue(PodcastDialogue.restore(listOf(valid[0], null, valid[2], valid[3])).isEmpty())
        assertTrue(PodcastDialogue.restore(valid.drop(1)).isEmpty())
        assertTrue(PodcastDialogue.restore(listOf(valid[0], valid[2], valid[1], valid[3])).isEmpty())
        assertTrue(PodcastDialogue.restore(valid.map { it.copy(text = "Not a question.") }).isEmpty())
        assertTrue(PodcastDialogue.restore(valid.map { it.copy(text = "x".repeat(2001)) }).isEmpty())
        assertTrue(PodcastDialogue.restore(List(4) { valid }.flatten()).isEmpty())
    }

    @Test fun invalidatedPodcastCannotRestoreOrWriteAnOldTranscript() {
        val lifetime = PodcastTranscriptLifetime()
        val original = requireNotNull(lifetime.ticket())
        var cached = false
        assertTrue(lifetime.runIfCurrent(original) { cached = true })
        lifetime.invalidate { cached = false }
        assertTrue(!lifetime.runIfCurrent(original) { cached = true })
        assertTrue(!cached)
        val current = requireNotNull(lifetime.ticket())
        assertTrue(lifetime.runIfCurrent(current) { cached = true })
        lifetime.invalidate(retire = true) { cached = false }
        assertEquals(null, lifetime.ticket())
        assertTrue(!lifetime.runIfCurrent(current) { cached = true })
        assertTrue(!cached)
        val replacement = PodcastTranscriptLifetime()
        assertTrue(replacement.runIfCurrent(requireNotNull(replacement.ticket())) { cached = true })
        assertTrue(!lifetime.runIfCurrent(current) { cached = false })
        assertTrue(cached)
    }

    @Test fun preservesLongTurnAndKeepsTypicalPodcastSentenceTogether() {
        val passage = ("A continuous explanation connects the ideas without dropping words. ").repeat(12).trim()
        assertEquals(passage, PodcastDialogue.sanitize(passage))
        val chunks = NeuralTextSegmenter.split(passage, maxChunk = 1000, maxText = 2000)
        assertEquals(listOf(passage), chunks)
    }

    @Test fun rejectsUnstructuredTextInsteadOfPretendingItIsAnAudioDiscussion() {
        assertThrows(IllegalArgumentException::class.java) {
            PodcastDialogue.parse("The document is about Android. This is a nice lecture.")
        }
    }

    @Test fun rejectsSingleSpeakerAndRemovesUnsupportedCitationTokens() {
        assertThrows(IllegalArgumentException::class.java) {
            PodcastDialogue.parse((1..5).joinToString("\n") {
                "HOST: This section introduces a new concept and describes a related example."
            })
        }
        assertTrue(PodcastDialogue.sanitize("Learning widgets [1] matters.").contains("Learning widgets"))
        assertTrue(PodcastDialogue.sanitize("Learning widgets [1] matters.").contains("matters."))
    }

    @Test fun combinesRepeatedRolesAndKeepsAlternatingQuestionAnswerPairs() {
        val parsed = PodcastDialogue.parse("""
            HOST: What is this chapter about?
            HOST: Why does it matter?
            GUIDE: It explains how storage preserves information.
            HOST: How is that different from memory?
            GUIDE: Memory holds information temporarily during active work.
            HOST: One last unfinished question?
        """.trimIndent())
        assertEquals(4, parsed.size)
        assertTrue(parsed.first().text.contains("Why does it matter?"))
        assertEquals(PodcastSpeaker.GUIDE, parsed.last().speaker)
        assertTrue(parsed.zipWithNext().all { (a, b) -> a.speaker != b.speaker })
    }


    @Test fun newEpisodesAreNarratedChapters() {
        val episode = PodcastDialogue.narration("A rolling ball slows down on a rough road.\nFriction resists motion and transfers energy as heat.")
        assertEquals(2, episode.size)
        assertTrue(episode.all { it.speaker == PodcastSpeaker.HOST })
        assertEquals(episode, PodcastDialogue.restore(episode))
        val script = """
            On a smooth floor the ball travels far. On a rough road it slows within a few steps.
            Friction acts where the ball and road meet. It resists their relative motion at the point of contact.
            Some of the energy of motion becomes heat. The ball slows down even though the energy has not disappeared.
            The next time a ball rolls to a stop, trace where its energy went. The surface matters.
        """.trimIndent()
        val evidence = "A ball slows on a rough road. Friction transfers energy of motion to heat."
        assertEquals(4, PodcastDialogue.lesson(script, evidence).size)
        assertThrows(IllegalArgumentException::class.java) {
            PodcastDialogue.lesson(script.replace("few steps", "78 steps"), evidence)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PodcastDialogue.lesson(script.lines().first().repeat(6) + "\nThe surface matters.", evidence)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PodcastDialogue.narration("QUESTION: Why does a ball slow down?\nANSWER: Friction acts on the ball.")
        }
    }
}
