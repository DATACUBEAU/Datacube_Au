package au.datacube.app.data.rag

import org.junit.Assert.*
import org.junit.Test

class VerifiedEmbeddingQueryCacheTest {
    private val original = VerifiedModelActivation.Identity(
        "/private/model", 1L, 42L, 1024L, 100L, 200L, "a".repeat(64)
    )
    @Test fun sameIdentityReusesVectorsButReplacementInvalidatesThem() {
        val cache = VerifiedEmbeddingQueryCache()
        for (replacement in listOf(original.copy(inode=43),original.copy(device=2),
            original.copy(changedSeconds=201),original.copy(publisherSha256="b".repeat(64)),null)) {
            cache.select(original)
            cache.put("query",floatArrayOf(1f,2f))
            cache.select(original.copy())
            assertArrayEquals(floatArrayOf(1f,2f),cache.get("query")!!,0f)
            cache.select(replacement)
            assertNull(cache.get("query"))
        }
        cache.put("query",floatArrayOf(1f))
        assertNull(cache.get("query"))
    }
    @Test fun boundedLruDoesNotExposeMutableVectorReferences() {
        val cache = VerifiedEmbeddingQueryCache()
        cache.select(original)
        val vector = floatArrayOf(1f,2f)
        cache.put("first",vector)
        vector[0] = 99f
        for (i in 1..15) cache.put("q$i",floatArrayOf(i.toFloat()))
        val first = requireNotNull(cache.get("first"))
        assertArrayEquals(floatArrayOf(1f,2f),first,0f)
        first[0] = 77f
        cache.put("overflow",floatArrayOf(3f))
        assertNull(cache.get("q1"))
        assertArrayEquals(floatArrayOf(1f,2f),cache.get("first")!!,0f)
        cache.clear()
        assertNull(cache.get("first"))
    }
}
