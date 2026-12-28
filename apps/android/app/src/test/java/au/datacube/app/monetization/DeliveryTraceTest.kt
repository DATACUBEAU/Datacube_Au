package au.datacube.app.monetization

import org.junit.Assert.*
import org.junit.Test

class DeliveryTraceTest {
    @Test fun keepsOnlyRecentStageCodesAndClearsOnAccountChange() {
        DeliveryTrace.clear()
        repeat(40) { DeliveryTrace.add(AdStage.CHECK_HTTP, code=400+it) }
        DeliveryTrace.add(AdStage.CHECK_HTTP, code=439)
        val rows = DeliveryTrace.snapshot().split(" > ")
        assertEquals(32, rows.size)
        assertEquals("CHECK_HTTP/408", rows.first())
        assertEquals("CHECK_HTTP/439", rows.last())
        DeliveryTrace.clear()
        assertEquals("No events", DeliveryTrace.snapshot())
    }
}
