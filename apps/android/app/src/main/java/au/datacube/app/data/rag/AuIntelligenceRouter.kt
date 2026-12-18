package au.datacube.app.data.rag

import java.util.Locale

/** Policy only: side effects remain with the existing authorized app controllers. */
internal object AuIntelligenceRouter {
    enum class Route { DIRECT, SINGLE_SHOT, MULTI_HOP, OVERVIEW }
    data class Plan(val route: Route, val queries: List<String>, val visual: Boolean, val preferSinglePass: Boolean = false)
    private val complex = Regex("""\b(compare|contrast|versus|difference|relationship|across|synthesize|evaluate|tradeoffs|pros and cons)\b""", RegexOption.IGNORE_CASE)
    private val split = Regex("""\s+(?:versus|vs\.?|and|with|to)\s+""", RegexOption.IGNORE_CASE)
    private val comparison = Regex("""^(?:please\s+)?(?:compare|contrast)\s+(.+?)[?.!]*$""", RegexOption.IGNORE_CASE)
    private val fillers = setOf("what","which","when","where","does","please","explain","about","this","that","these","those","document","textbook","could","would","should","tell","from","give","find","show","compare","contrast","difference","between","versus","with","and","the","for","how","why","are","you","your","me","is","in","of","to","a","an")
    internal fun terms(text: String): Set<String> = Regex("""[\p{L}\p{N}][\p{L}\p{N}-]*""")
        .findAll(text.lowercase(Locale.ROOT)).map { it.value }.filter { it.length >= 2 && it !in fillers }.take(80).toSet()

    fun libraryIntent(question: String): GistIntent = GistRequestRouter.classify(question)
    fun documentGreeting(question: String): Boolean = DocumentChatIntent.isGreeting(question)
    fun shouldSearchLibrary(question: String, intent: GistIntent, inCollection: Boolean, groundedFollowUp: Boolean): Boolean =
        if (inCollection) !ScopedChatRouting.isSocialGreeting(question) && !documentGreeting(question)
        else intent == GistIntent.DOCUMENT_SEARCH || groundedFollowUp

    fun plan(question: String, retrievalQuery: String, grounded: Boolean, overview: Boolean = false,
        effort: AuEffort = AuEffort.BALANCED): Plan {
        val visual = AuTeachingPolicy.plan(question).visual == AuTeachingPolicy.Visual.REQUESTED
        val route = when {
            !grounded -> Route.DIRECT
            overview -> Route.OVERVIEW
            effort != AuEffort.FAST && complex.containsMatchIn(AuVisualProtocol.stripCall(AuVisualProtocol.latestRequest(question))) -> Route.MULTI_HOP
            else -> Route.SINGLE_SHOT
        }
        val queries = mutableListOf(AuVisualProtocol.retrievalText(retrievalQuery))
        if (route == Route.MULTI_HOP) {
            comparison.matchEntire(AuVisualProtocol.stripCall(AuVisualProtocol.latestRequest(question)))?.groupValues?.getOrNull(1)
                ?.split(split, limit = 2)?.map { it.trim() }?.takeIf { it.size == 2 && it.all { s -> s.length >= 2 } }
                ?.forEach { queries.add(it) }
        }
        return Plan(route, queries.filter { it.isNotBlank() }.distinct().take(3), visual, effort.ordinal <= AuEffort.BALANCED.ordinal)
    }

    /** At most three planned queries plus one recovery for a failed/empty result.
     * No inference while holding an embedding or chat engine lock. */
    suspend fun <T> retrieve(plan: Plan, limit: Int, search: suspend (String) -> List<T>,
        key: (T) -> Any, report: suspend (String) -> Unit = {}, coverageText: ((T) -> String)? = null): List<T> {
        val original = plan.queries.firstOrNull() ?: return emptyList()
        if (plan.route == Route.DIRECT) return emptyList()
        val ranked = mutableListOf<List<T>>()
        for ((index, query) in plan.queries.withIndex()) {
            if (index > 0) report("Searching related part ${index + 1} of ${plan.queries.size}")
            ranked.add(search(query))
            if (index == 0 && plan.preferSinglePass && coverageText != null && plan.queries.size > 1 && ranked.first().isNotEmpty()) {
                val covered = ranked.first().flatMap { terms(coverageText(it)) }.toSet()
                if (plan.queries.drop(1).all { sub -> terms(sub).let { it.isNotEmpty() && covered.containsAll(it) } }) {
                    report("Initial passages cover the requested comparison topics; skipped redundant searches")
                    break
                }
            }
        }
        val missing = ranked.indexOfFirst { it.isEmpty() }
        val retryTarget = when {
            ranked.all { it.isEmpty() } -> original
            plan.route == Route.MULTI_HOP && missing > 0 -> plan.queries[missing]
            else -> null
        }
        if (retryTarget != null) {
            val retry = terms(retryTarget).take(8).joinToString(" ")
            if (retry.isNotBlank() && plan.queries.none { it.trim().equals(retry, ignoreCase = true) }) {
                report("Some evidence missing · retrying with focused terms")
                ranked.add(search(retry))
            }
        }
        // Reserve a result from each successful search before filling remaining slots.
        val seen = hashSetOf<Any>()
        val result = mutableListOf<T>()
        for (index in 0 until limit.coerceIn(1, 8)) {
            for (hits in ranked) {
                val item = hits.getOrNull(index) ?: continue
                if (seen.add(key(item))) result.add(item)
                if (result.size >= limit.coerceIn(1, 8)) return result
            }
        }
        return result
    }
}
