package au.datacube.app.monetization

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TestRewardVideoEventsTest {
    @Test fun completionNeedsPresentationAndDismissalBeforeServerVerification() = runBlocking {
        val events = TestRewardVideoEvents()
        events.displayed()
        events.completed()
        events.completed()
        assertFalse(events.result.isCompleted)
        events.hidden()
        events.failed()
        assertEquals(TestVideoResult.AWAITING_VERIFICATION, events.result.await())
    }

    @Test fun earlyDismissalOrNoFillCannotBecomeACompletedVideo() = runBlocking {
        val closed = TestRewardVideoEvents()
        closed.completed()
        closed.displayed()
        closed.hidden()
        closed.completed()
        closed.hidden()
        assertEquals(TestVideoResult.DISMISSED, closed.result.await())
        val failed = TestRewardVideoEvents()
        failed.failed()
        failed.displayed()
        failed.completed()
        failed.hidden()
        assertEquals(TestVideoResult.UNAVAILABLE, failed.result.await())
    }
}
