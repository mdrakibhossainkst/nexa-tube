package com.nexa.tube.data

import kotlinx.coroutines.CancellationException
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
 *
 * 1.0.5:
 *  - Home, Shorts and Subscriptions never run out: [homeMore], [shortsMore], [subscriptionMore]
 *    keep producing new pages (search continuations, related videos of more seeds, more channels).
 *  - When the user is signed in with Google and allows it, Home is the YouTube account's own
 *    personalised feed (with its continuation pages); any failure falls back to the on-device feed.
 */
class Recommender(private val library: Library, private val settings: SettingsStore) {

    private fun starterQueries(): List<String> =
        if (settings.value.language == "bn") listOf("বাংলা নতুন গান", "বাংলা নাটক", "বাংলা খবর আজকের", "রান্নার রেসিপি", "ইসলামিক ওয়াজ", "বাংলা কার্টুন")
        else listOf("new music video", "trending today", "tech review", "funny videos", "documentary", "cooking recipe")

    /** Extra topics so the endless Home always has somewhere new to go. */
    private fun topicQueries(): List<String> =
        if (settings.value.language == "bn") listOf("বাংলা গান", "বাংলা নাটক নতুন", "বাংলা ফানি ভিডিও", "বাংলা ভ্রমণ ভ্লগ", "বাংলা ডকুমেন্টারি", "ক্রিকেট হাইলাইটস", "বাংলা পডকাস্ট", "বাংলা সিনেমা", "প্রযুক্তি রিভিউ বাংলা", "গেমিং বাংলা")
        else listOf("music video", "gaming", "news today", "sports highlights", "comedy", "learn tutorial", "travel vlog", "podcast", "movie trailer", "science explained", "football highlights", "street food")

    private val kidsQueries = listOf(
        "kids cartoon bangla", "nursery rhymes", "kids learning videos", "bangla cartoon golpo",
        "kids songs", "animal videos for kids", "kids stories", "abc song for kids", "drawing for kids", "science for kids",
    )

    /** Short search phrases from what the user watched / liked. */
    private fun historyQueries(st: LibraryState): List<String> =
        ((st.history.take(15).map { it.item } + st.favorites.take(10)).filter { !it.isShort }.flatMap { v ->
            listOf(v.title.split(Regex("\\s+")).filter { it.length > 1 }.take(4).joinToString(" "), v.channel)
        }).map { it.trim() }.filter { it.length >= 3 }.distinct()

    // ------------------------------------------------------------------ Home

    /** True when the current Home feed came from the signed-in YouTube account. */
    @Volatile var homeFromAccount: Boolean = false
        private set
    @Volatile private var accountCont: String? = null
    private var homeGen = MoreGenerator()

    /** First page of Home. Resets the endless paging. */
    suspend fun homeFeed(): List<VideoItem> {
        homeGen = MoreGenerator()
        homeFromAccount = false
        accountCont = null
        val cookie = YouTubeAccount.cookieIfEnabled(settings.value)
        if (cookie != null) {
            try {
                val p = InnerTube.accountHome(cookie)
                val hidden = library.state.value.hiddenIds
                val items = p.items.filter { !it.isShort && it.id !in hidden }.distinctBy { it.id }
                if (items.isNotEmpty()) {
                    homeFromAccount = true
                    accountCont = p.continuation
                    return items
                }
                YouTubeAccount.log("home", null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                YouTubeAccount.log("home", e)
            }
        }
        return localHomeFeed()
    }

    /**
     * Next page of Home after [current]. Account feed first (its continuation pages); when that
     * ends or fails, the on-device generator takes over, so Home never runs out.
     * Throws only when every request of a page failed (the screen then shows a retry row).
     */
    suspend fun homeMore(current: List<VideoItem>): List<VideoItem> {
        val seen = current.map { it.id }.toHashSet()
        val hidden = library.state.value.hiddenIds
        if (homeFromAccount) {
            val c = accountCont
            val cookie = if (c != null) YouTubeAccount.cookieIfEnabled(settings.value) else null
            if (c != null && cookie != null) {
                try {
                    val p = InnerTube.accountHome(cookie, c)
                    accountCont = p.continuation
                    val fresh = p.items.filter { !it.isShort && it.id !in seen && it.id !in hidden }.distinctBy { it.id }
                    if (fresh.isNotEmpty()) return fresh
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    YouTubeAccount.log("home (more)", e)
                    accountCont = null
                }
            } else accountCont = null
        }
        return homeGen.next(current, seen)
    }

    private suspend fun localHomeFeed(): List<VideoItem> = coroutineScope {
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

    /**
     * Endless on-device Home pages. Each page mixes: searches that continue where their last
     * page stopped (continuation tokens), related videos of seeds not used yet (history,
     * favourites, then videos already in the feed) and one not-yet-used subscribed channel.
     */
    private inner class MoreGenerator {
        private val conts = HashMap<String, String>()   // query -> token of its next page
        private val done = HashSet<String>()             // queries read to the end
        private val usedSeeds = HashSet<String>()
        private val usedChannels = HashSet<String>()

        suspend fun next(current: List<VideoItem>, seen: Set<String>): List<VideoItem> {
            repeat(3) {
                val r = page(current, seen)
                if (r.isNotEmpty()) return r
            }
            return emptyList()
        }

        private fun pickSeeds(st: LibraryState, current: List<VideoItem>): List<VideoItem> {
            val own = (st.history.map { it.item } + st.favorites).filter { !it.isShort && it.id !in usedSeeds }.distinctBy { it.id }.take(2)
            val extra = if (own.size >= 2) emptyList()
            else current.takeLast(60).filter { !it.isShort && it.id !in usedSeeds }.shuffled().take(2 - own.size)
            val out = own + extra
            out.forEach { usedSeeds.add(it.id) }
            return out
        }

        private fun pickChannel(st: LibraryState): ChannelItem? {
            val ch = st.subscriptions.filter { it.id !in usedChannels }.randomOrNull() ?: return null
            usedChannels.add(ch.id)
            return ch
        }

        private suspend fun page(current: List<VideoItem>, seen: Set<String>): List<VideoItem> = coroutineScope {
            val st = library.state.value
            val kids = settings.value.kidsMode
            var pool = (if (kids) kidsQueries else historyQueries(st) + starterQueries() + topicQueries()).distinct().filter { it !in done }
            if (pool.isEmpty()) {
                done.clear(); conts.clear()
                pool = (if (kids) kidsQueries else starterQueries() + topicQueries()).distinct()
            }
            val going = pool.filter { conts.containsKey(it) }.shuffled()
            val fresh = pool.filter { !conts.containsKey(it) }.shuffled()
            val picks = (going.take(1) + fresh.take(1) + going.drop(1).take(1) + fresh.drop(1).take(1)).distinct().take(if (kids) 3 else 2)

            val searchJobs = picks.map { q ->
                val tok = conts[q]
                async { q to runCatching { InnerTube.search(q, tok) } }
            }
            val seedJobs = if (kids) emptyList() else pickSeeds(st, current).map { s ->
                async { runCatching { InnerTube.next(s.id).related } }
            }
            val ch = if (kids) null else pickChannel(st)
            val chJob = if (ch == null) null else async { runCatching { InnerTube.channel(ch.id).second.items.take(8) } }

            val lists = ArrayList<List<VideoItem>>()
            var ok = 0
            var firstError: Throwable? = null
            for ((q, r) in searchJobs.awaitAll()) {
                val p = r.getOrNull()
                if (p == null) { if (firstError == null) firstError = r.exceptionOrNull(); continue }
                ok++
                lists.add(p.items)
                val c = p.continuation
                if (c != null) conts[q] = c else { conts.remove(q); done.add(q) }
            }
            for (r in seedJobs.awaitAll()) {
                val l = r.getOrNull()
                if (l == null) { if (firstError == null) firstError = r.exceptionOrNull(); continue }
                ok++
                lists.add(l)
            }
            if (chJob != null) {
                val r = chJob.await()
                val l = r.getOrNull()
                if (l == null) { if (firstError == null) firstError = r.exceptionOrNull() } else { ok++; lists.add(l) }
            }

            // Interleave the sources so a page is varied, not one search after another.
            val merged = LinkedHashMap<String, VideoItem>()
            val maxLen = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until maxLen) for (l in lists) {
                val v = l.getOrNull(i) ?: continue
                if (v.isShort || v.id in seen || v.id in st.hiddenIds || (kids && v.isLive)) continue
                merged.putIfAbsent(v.id, v)
            }
            val err = firstError
            if (merged.isEmpty() && ok == 0 && err != null) throw err
            val watched = st.history.map { it.item.id }.toHashSet()
            val (newOnes, seenBefore) = merged.values.partition { it.id !in watched }
            newOnes + seenBefore
        }
    }

    // ---------------------------------------------------------------- Shorts

    suspend fun shorts(): List<VideoItem> = coroutineScope {
        val st = library.state.value
        val base = if (settings.value.kidsMode) listOf("kids shorts cartoon")
        else (st.history.take(5).map { it.item.title.split(" ").take(3).joinToString(" ") + " #shorts" } + starterQueries().map { "$it #shorts" }).shuffled().take(4)
        base.map { q -> async { runCatching { InnerTube.search(q).items }.getOrDefault(emptyList()) } }
            .awaitAll().flatten().filter { it.isShort && it.id !in st.hiddenIds }.distinctBy { it.id }.shuffled()
    }

    private var shortsChain: SearchChain? = null

    private fun newShortsChain(): SearchChain {
        val st = library.state.value
        val qs = if (settings.value.kidsMode) listOf("kids shorts cartoon", "kids shorts", "cartoon shorts for kids", "nursery rhymes shorts", "animal shorts for kids")
        else (st.history.take(10).map { it.item.title.split(" ").take(3).joinToString(" ") + " #shorts" } +
            starterQueries().map { "$it #shorts" } + topicQueries().map { "$it #shorts" }).distinct().shuffled()
        return SearchChain(qs)
    }

    /** More Shorts not in [seen]; follows search continuations so the Shorts tab never ends. */
    suspend fun shortsMore(seen: Set<String>): List<VideoItem> {
        val hidden = library.state.value.hiddenIds
        repeat(4) {
            val chain = shortsChain?.takeIf { !it.exhausted } ?: newShortsChain().also { shortsChain = it }
            val got = chain.next().filter { it.isShort && it.id !in seen && it.id !in hidden }.distinctBy { it.id }
            if (got.isNotEmpty()) return got
        }
        return emptyList()
    }

    // --------------------------------------------------------- Subscriptions

    /** channel id -> continuation token of its next page of uploads (insertion order = rotation). */
    private val subsConts = LinkedHashMap<String, String>()
    /** channel id -> uploads already loaded but not shown yet. */
    private val subsLeft = LinkedHashMap<String, List<VideoItem>>()

    /** More subscription videos can still be loaded. */
    val subsHasMore: Boolean get() = subsConts.isNotEmpty() || subsLeft.isNotEmpty()

    suspend fun subscriptionFeed(): List<VideoItem> = coroutineScope {
        // Imported lists can hold hundreds of channels: fetch at most 6 at a time.
        val gate = kotlinx.coroutines.sync.Semaphore(6)
        val res = library.state.value.subscriptions.map { ch ->
            async { gate.acquire(); try { ch.id to runCatching { InnerTube.channel(ch.id).second }.getOrNull() } finally { gate.release() } }
        }.awaitAll()
        subsConts.clear(); subsLeft.clear()
        val out = ArrayList<VideoItem>()
        for ((id, page) in res) {
            if (page == null) continue
            out.addAll(page.items.take(10))
            val rest = page.items.drop(10)
            if (rest.isNotEmpty()) subsLeft[id] = rest
            val c = page.continuation
            if (c != null) subsConts[id] = c
        }
        out.filter { !it.isShort }.distinctBy { it.id }
    }

    /** Next subscription videos not in [seen]: rest of loaded pages first, then next pages of up to 8 channels. */
    suspend fun subscriptionMore(seen: Set<String>): List<VideoItem> = coroutineScope {
        val st = library.state.value
        val names = st.subscriptions.associateBy { it.id }
        fun fix(id: String, l: List<VideoItem>): List<VideoItem> =
            l.map { v -> if (v.channel.isEmpty()) v.copy(channel = names[id]?.name.orEmpty(), channelId = v.channelId ?: id) else v }
        fun keep(l: List<VideoItem>): List<VideoItem> = l.filter { !it.isShort && it.id !in seen && it.id !in st.hiddenIds }.distinctBy { it.id }

        if (subsLeft.isNotEmpty()) {
            val out = ArrayList<VideoItem>()
            for (id in subsLeft.keys.toList()) {
                val l = subsLeft[id] ?: continue
                out.addAll(fix(id, l.take(10)))
                val rest = l.drop(10)
                if (rest.isEmpty()) subsLeft.remove(id) else subsLeft[id] = rest
            }
            val fresh = keep(out)
            if (fresh.isNotEmpty()) return@coroutineScope fresh
        }
        val batch = subsConts.entries.take(8).map { it.key to it.value }
        if (batch.isEmpty()) return@coroutineScope emptyList<VideoItem>()
        val res = batch.map { (id, tok) -> async { Triple(id, tok, runCatching { InnerTube.channel(id, tok).second }) } }.awaitAll()
        var ok = 0
        var firstError: Throwable? = null
        val out = ArrayList<VideoItem>()
        for ((id, tok, r) in res) {
            subsConts.remove(id)
            val page = r.getOrNull()
            if (page == null) {
                if (firstError == null) firstError = r.exceptionOrNull()
                subsConts[id] = tok          // keep it, try again later (moved to the end of the rotation)
                continue
            }
            ok++
            out.addAll(fix(id, page.items.take(10)))
            val rest = page.items.drop(10)
            if (rest.isNotEmpty()) subsLeft[id] = rest
            val c = page.continuation
            if (c != null) subsConts[id] = c
        }
        val err = firstError
        if (ok == 0 && err != null) throw err
        keep(out)
    }
}
