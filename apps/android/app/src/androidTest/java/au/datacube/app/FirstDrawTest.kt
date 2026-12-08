package au.datacube.app

import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class FirstDrawTest {
    @Test
    fun maintenanceRunsAfterTheFirstDrawAndOnlyOnce() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val completed = CountDownLatch(1)
            val drawsAtCallback = mutableListOf<Int>()
            var draws = 0
            scenario.onActivity { activity ->
                val view = object : View(activity) {
                    override fun onDraw(canvas: Canvas) {
                        super.onDraw(canvas)
                        draws++
                    }
                }
                activity.setContentView(view)
                view.afterNextDraw {
                    drawsAtCallback.add(draws)
                    if (drawsAtCallback.size == 1) {
                        view.afterNextDraw { completed.countDown() }
                        view.invalidate()
                    }
                }
                assertTrue(drawsAtCallback.isEmpty())
            }
            assertTrue("Two draws must complete", completed.await(10, TimeUnit.SECONDS))
            scenario.onActivity {
                assertEquals(1, drawsAtCallback.size)
                assertTrue(drawsAtCallback.single() > 0)
                assertTrue(draws > drawsAtCallback.single())
            }
        }
    }
}
