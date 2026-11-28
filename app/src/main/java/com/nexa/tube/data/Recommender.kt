package com.nexa.tube.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * On-device recommendations. Nothing leaves the phone except ordinary
 * anonymous "related videos" / search / channel requests:
 *  - seeds = recently watched + favourites (weighted by recency)
 *  - related videos of those seeds are scored by how often they show up,
 *    plus latest uploads of local subscriptions
 *  - already-watched and "not interested" items are pushed down/removed
 * With an empty history a few locale-based starter searches are used.
 */
class Recommender(private val library: Library, private val settings: SettingsStore) {

    private fun starterQueries(): List<String> =
        if (settings.value.language == "bn") listOf("বাংলা নতুন গান", "বাংলা নাটক", "বাংলা খবর আজকের", "রান্নার রেসিপি", "ইসলামিক ওয়াজ", "বাংলা কার্টুন")
        else listOf("new music video", "trending today", "tech review", "funny videos", "documentary", "cooking recipe")

    suspend fun homeFeed(): List<VideoItem> = coroutineScope {
        val st = library.state.value
        val kids = settings.value.kidsMode
        val seeds = (st.history.map { it.item } + st.favorites).filter { !it.isShort }.distinctBy { it.id }.take(6)
        val watched = st.history.map { it.item.id }.toSet()
        val scores = HashMap<String, Double>()
        val items = HashMap<String, VideoItem>()

        if (kids) {
            val qs = listOf("kids cartoon bangla", "nursery rhymes", "kids learning videos", "bangla cartoon golpo")
            return@coroutineScope qs.map { q -> async { runCatching { InnerTube.search(q).items }.getOrDefault(emptyList()) } }
                .awaitAll().flatten().filter { !it.isShort && !it.isLive && it.id !in st.hiddenIds }.distinctBy { it.id }.shuffled()
        }

        val related = seeds.mapIndexed { i, seed ->
            async { i to runCatching { InnerTube.next(seed.id).related }.getOrDefault(emptyList()) }
        }
        val subs = st.subscriptions.shuffled().take(4).map { ch ->
            async { runCatching { InnerTube.channel(ch.id).second.items.take(6) }.getOrDefault(emptyList()) }
        }
        for ((rank, list) in related.awaitAll()) {
            val w = 1.0 / (1 + rank)
            list.forEachIndexed { pos, v ->
                items.putIfAbsent(v.id, v)
                scores[v.id] = (scores[v.id] ?: 0.0) + w * (1.0 - pos / 40.0).coerceAtLeast(0.2)
            }
        }
        for (list in subs.awaitAll()) for (v in list) {
            items.putIfAbsent(v.id, v); scores[v.id] = (scores[v.id] ?: 0.0) + 0.8
        }
        if (items.size < 12) {
            starterQueries().shuffled().take(3).map { q -> async { runCatching { InnerTube.search(q).items }.getOrDefault(emptyList()) } }
                .awaitAll().flatten().forEach { v -> items.putIfAbsent(v.id, v); scores.putIfAbsent(v.id, 0.3 + Math.random() * 0.2) }
        }
        items.values
            .filter { it.id !in st.hiddenIds && !it.isShort }
            .sortedByDescending { (scores[it.id] ?: 0.0) * (if (it.id in watched) 0.25 else 1.0) + Math.random() * 0.15 }
    }

    suspend fun shorts(): List<VideoItem> = coroutineScope {
        val st = library.state.value
        val base = if (settings.value.kidsMode) listOf("kids shorts cartoon")
        else (st.history.take(5).map { it.item.title.split(" ").take(3).joinToString(" ") + " #shorts" } + starterQueries().map { "$it #shorts" }).shuffled().take(4)
        base.map { q -> async { runCatching { InnerTube.search(q).items }.getOrDefault(emptyList()) } }
            .awaitAll().flatten().filter { it.isShort && it.id !in st.hiddenIds }.distinctBy { it.id }.shuffled()
    }

    suspend fun subscriptionFeed(): List<VideoItem> = coroutineScope {
        // Imported lists can hold hundreds of channels: fetch at most 6 at a time.
        val gate = kotlinx.coroutines.sync.Semaphore(6)
        library.state.value.subscriptions.map { ch ->
            async { gate.acquire(); try { runCatching { InnerTube.channel(ch.id).second.items.take(10) }.getOrDefault(emptyList()) } finally { gate.release() } }
        }.awaitAll().flatten().filter { !it.isShort }.distinctBy { it.id }
    }
}
