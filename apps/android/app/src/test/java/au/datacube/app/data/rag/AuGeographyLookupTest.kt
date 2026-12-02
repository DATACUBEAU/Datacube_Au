package au.datacube.app.data.rag

import org.junit.Assert.*
import org.junit.Test

class AuGeographyLookupTest {
    @Test fun rejectsEmptyControlAndOversizedInput() {
        assertNull(AuGeographyLookup.searchUrl("   "))
        assertNull(AuGeographyLookup.searchUrl("Paris\n"))
        assertNull(AuGeographyLookup.searchUrl("a".repeat(121)))
    }

    @Test fun escapesQueryAndKeepsFixedHttpsDestination() {
        assertEquals("https://www.google.com/maps/search/?api=1&query=Mount+Kilimanjaro",
            AuGeographyLookup.searchUrl(" Mount Kilimanjaro "))
        assertEquals("https://www.google.com/maps/search/?api=1&query=A%26api%3D0%23B",
            AuGeographyLookup.searchUrl("A&api=0#B"))
        assertTrue(AuGeographyLookup.searchUrl("東京")!!.endsWith("%E6%9D%B1%E4%BA%AC"))
        assertTrue(AuGeographyLookup.searchUrl("https://example.org")!!.startsWith("https://www.google.com/maps/search/?api=1&query="))
    }
}
