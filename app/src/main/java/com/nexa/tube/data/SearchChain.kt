package com.nexa.tube.data

/**
 * 1.0.5 — endless search results for infinite feeds: walks a list of queries, following each
 * query's continuation token page by page, then moves on to the next query.
 * Not thread-safe: callers make one request at a time.
 */
class SearchChain(private val queries: List<String>) {
    private var index = 0
    private var token: String? = null

    /** Every query has been read to its last page. */
    val exhausted: Boolean get() = index >= queries.size

    /** Next page (raw, may contain items already shown). Network errors are thrown. */
    suspend fun next(): List<VideoItem> {
        if (exhausted) return emptyList()
        val q = queries[index]
        val p = InnerTube.search(q, token)
        token = p.continuation
        if (token == null) index++
        return p.items
    }

    /** Next items not in [seen] that pass [keep]; reads up to [tries] pages to find some. */
    suspend fun nextFresh(seen: Set<String>, keep: (VideoItem) -> Boolean, tries: Int = 3): List<VideoItem> {
        repeat(tries) {
            if (exhausted) return emptyList()
            val got = next().filter { keep(it) && it.id !in seen }.distinctBy { it.id }
            if (got.isNotEmpty()) return got
        }
        return emptyList()
    }

    companion object {
        /** A Home topic chip: the topic itself, then a few close variants for more pages. */
        fun forTopic(topic: String) = SearchChain(listOf(topic, "$topic new", "$topic latest", "$topic best", "$topic popular", "$topic today"))
    }
}
