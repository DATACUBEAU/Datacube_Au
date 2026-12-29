package au.datacube.app.audio

import au.datacube.app.data.rag.RagEvidence
import org.junit.Test

class PodcastLessonPlanTest {
    private fun passages(count: Int, dense: Boolean = false) = List(count) {
        RagEvidence("Section $it " + (if (dense) "because the equation means " else "a simple reading of ") +
            "one idea with a practical application ".repeat(16), null)
    }

    @Test fun adaptiveSize() {
        val source = passages(24)
        fun count(depth: PodcastDepth) = PodcastLessonPlan.plan(source, depth, false).size
        check(count(PodcastDepth.QUICK) == 2)
        check(count(PodcastDepth.DEEP) > count(PodcastDepth.STANDARD))
        check(PodcastLessonPlan.plan(passages(24, true), PodcastDepth.AUTO, false).size > count(PodcastDepth.AUTO))
        check(PodcastLessonPlan.plan(source.take(1), PodcastDepth.AUTO, false).size == 1)
        check(runCatching { PodcastLessonPlan.plan(emptyList(), PodcastDepth.AUTO, false) }.isFailure)
    }

    @Test fun boundedBook() {
        val book = passages(200)
        val plan = PodcastLessonPlan.plan(book, PodcastDepth.DEEP, true)
        check(plan.size == 36)
        check(plan.first().evidence.first() == book.first() && plan.last().evidence.last() == book.last())
        check(plan[18].evidence.first() == book[100])
        check(plan.all { it.target <= 150 && it.evidence.size <= 3 && it.tokens <= 412 })
        check(PodcastLessonPlan.plan(book + book, PodcastDepth.DEEP, true) == plan)
    }

    @Test fun partialLessons() {
        val turn = PodcastTurn(PodcastSpeaker.HOST, "An example of a saved chapter.")
        check(PodcastLessonPlan.validSaved(listOf(turn), 1))
        check(PodcastLessonPlan.validSaved(listOf(turn), 36))
        check(!PodcastLessonPlan.validSaved(listOf(turn), 37))
        check(!PodcastLessonPlan.validSaved(listOf(turn, turn), 2))
        check(!PodcastLessonPlan.validSaved(listOf(turn.copy(text = "An unfinished chapter")), 2))
    }
}
