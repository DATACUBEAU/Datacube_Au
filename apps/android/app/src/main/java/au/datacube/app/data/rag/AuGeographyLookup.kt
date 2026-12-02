package au.datacube.app.data.rag

import java.net.URLEncoder

/** Explicit public-place lookup only. No document, account or location data is collected. */
internal object AuGeographyLookup {
    const val MAX_QUERY_LENGTH = 120
    fun searchUrl(input: String): String? {
        if (input.length > MAX_QUERY_LENGTH || input.any { it.isISOControl() }) return null
        val query = input.trim()
        if (query.isEmpty()) return null
        val encoded = URLEncoder.encode(query, "UTF-8")
        return "https://www.google.com/maps/search/?api=1&query=" + encoded
    }
}
