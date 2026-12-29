package au.datacube.app.ui.common

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Test

class DiagramCameraTest {
    @Test fun focusAndFit() {
        val area = DiagramBounds(360, 300, 720, 600)
        check(area.fit == DiagramCamera(.5f))
        val zoomed = area.move(area.fit, 2f, 120f, 180f)
        check(zoomed == DiagramCamera(1f, 60f, -30f))
        check(area.move(zoomed, .1f, 0f, 0f) == area.fit)
        check(area.move(zoomed, Float.NaN, 1f, 0f) == zoomed)
    }

    @Test fun panLimits() {
        val area = DiagramBounds(360, 300, 720, 200)
        val moved = area.move(area.fit, 2f, 180f, 150f, -5000f, 9000f)
        check(moved == DiagramCamera(1f, -180f, 0f))
        check(area.move(moved, 30f, 180f, 150f, 9000f, -9000f) == DiagramCamera(3f, 900f, -150f))
    }

    @Test fun randomGestures() {
        val r = Random(150)
        for ((w, h) in listOf(320 to 340, 1080 to 1700, 1200 to 320, 900 to 1400)) {
            val area = DiagramBounds(w, h, 2700, 1000)
            var view = area.fit
            repeat(2500) {
                view = area.move(view, .5f + r.nextFloat(), r.nextFloat()*w, r.nextFloat()*h,
                    r.nextFloat()*500-250, r.nextFloat()*500-250)
                check(view.scale in area.fit.scale..3f)
                check(abs(view.x) <= maxOf(0f, (area.paperWidth * view.scale - w)/2))
                check(abs(view.y) <= maxOf(0f, (area.paperHeight * view.scale - h)/2))
            }
        }
    }
}
