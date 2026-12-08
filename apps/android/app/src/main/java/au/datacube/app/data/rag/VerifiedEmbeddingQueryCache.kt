package au.datacube.app.data.rag

/** Small process-local cache; only a known, matching publisher/file identity
 * can retain vectors. The gate serializes all use. Return defensive copies. */
internal class VerifiedEmbeddingQueryCache {
    private var identity: VerifiedModelActivation.Identity? = null
    private val entries = LinkedHashMap<String, FloatArray>(16, .75f, true)

    fun select(current: VerifiedModelActivation.Identity?) {
        if (current == null || identity != current) {
            entries.clear()
            identity = current
        }
    }

    fun get(query: String): FloatArray? =
        if (identity == null) null else entries[query]?.copyOf()

    fun put(query: String, vector: FloatArray) {
        if (identity == null) return
        entries[query] = vector.copyOf()
        while (entries.size > 16) entries.remove(entries.keys.first())
    }

    fun clear() {
        identity = null
        entries.clear()
    }
}
