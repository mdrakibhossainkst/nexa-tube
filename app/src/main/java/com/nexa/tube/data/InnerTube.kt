package com.nexa.tube.data

import com.nexa.tube.util.*
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * NexaTube's own InnerTube client (no third-party extractor library).
 *  - player:  ANDROID_VR client (direct, un-ciphered stream URLs)
 *  - search / next / browse: WEB client
 *  - music:   WEB_REMIX client (music.youtube.com)
 * No account and no tracking: each request only carries a locale plus the
 * anonymous visitor cookies youtube.com itself sets for every browser
 * (3.0.2 — without them YouTube bot-checks the API with HTTP 403 most of
 * the time, which was the real "Couldn't load" cause).
 */
object InnerTube {
    private const val WEB_VERSION = "2.20251218.01.00"
    private const val REMIX_VERSION = "1.20251117.01.00"
    private const val VR_VERSION = "1.62.27"
    const val VR_UA = "com.google.android.apps.youtube.vr.oculus/$VR_VERSION (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    private const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36"
    private const val SONGS_FILTER = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
    private const val CHANNEL_VIDEOS = "EgZ2aWRlb3PyBgQKAjoA"
    private const val CHANNEL_SHORTS = "EgZzaG9ydHPyBgUKA5oBAA%3D%3D"
    /** 1.0.11: the channel's Playlists tab (params read from a real channel browse response). */
    private const val CHANNEL_PLAYLISTS = "EglwbGF5bGlzdHPyBgoKCEIGCgIQaCIA"

    var hl = "en"
    var gl = "BD"

    val http: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(AnonCookies)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        // 1.0.4: retry on network errors right after start / wake (the false "No internet")
        .addInterceptor(com.nexa.tube.util.Net.RetryInterceptor { InnerTube.http.connectionPool.evictAll() })
        .build()

    private val JSON_TYPE = "application/json".toMediaType()

    private fun client(name: String, version: String): JSONObject = JSONObject().apply {
        put("clientName", name); put("clientVersion", version); put("hl", hl); put("gl", gl)
    }

    /**
     * 3.0.2: anonymous visitor cookies (VISITOR_INFO1_LIVE, YSC, …) exactly as
     * youtube.com sets them for a fresh browser. Proven live 2026-12-29: the
     * same InnerTube search without cookies -> HTTP 403 "Sorry…" (bot check)
     * on every client; after one GET of youtube.com, with its cookies ->
     * HTTP 200 with videos. Only an allowlist of anonymous names is ever
     * stored, so signed-in account cookies can never leak into this jar or
     * to disk. Requests that carry their own Cookie header (account calls)
     * are left untouched by OkHttp.
     */
    object AnonCookies : CookieJar {
        private val allowed = setOf(
            "VISITOR_INFO1_LIVE", "VISITOR_PRIVACY_METADATA", "YSC", "GPS",
            "__Secure-YNID", "__Secure-ROLLOUT_TOKEN", "PREF", "SOCS", "CONSENT",
        )
        private val store = java.util.concurrent.ConcurrentHashMap<String, Cookie>()
        @Volatile private var prefs: android.content.SharedPreferences? = null
        @Volatile var savedAt = 0L
            private set

        fun init(context: Context) {
            val p = context.getSharedPreferences("nexatube_cookies", Context.MODE_PRIVATE)
            prefs = p
            savedAt = p.getLong("at", 0L)
            runCatching {
                val o = JSONObject(p.getString("cookies", "{}") ?: "{}")
                o.keys().forEach { name ->
                    if (name in allowed) store[name] = Cookie.Builder()
                        .name(name).value(o.optString(name)).domain("youtube.com").path("/").build()
                }
            }
        }

        fun hasVisitorCookie(): Boolean = store.containsKey("VISITOR_INFO1_LIVE")

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (!url.host.endsWith("youtube.com")) return
            var changed = false
            for (c in cookies) if (c.name in allowed && c.value.isNotEmpty()) { store[c.name] = c; changed = true }
            if (changed) {
                savedAt = System.currentTimeMillis()
                runCatching {
                    val o = JSONObject()
                    store.forEach { (name, c) -> o.put(name, c.value) }
                    prefs?.edit()?.putString("cookies", o.toString())?.putLong("at", savedAt)?.apply()
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            if (url.host.endsWith("youtube.com")) store.values.toList() else emptyList()
    }

    @Volatile private var cookieRefresh: Deferred<Boolean>? = null

    /**
     * One plain GET of youtube.com (like opening it in a browser): the jar
     * keeps the anonymous visitor cookies it sets, and the page's own
     * visitorData replaces ours. Deduped while in flight.
     */
    private fun refreshAnonCookies(): Deferred<Boolean> = synchronized(visitorLock) {
        cookieRefresh?.let { if (it.isActive) return it }
        val d = bgScope.async {
            runCatching {
                val req = Request.Builder().url("https://www.youtube.com/?hl=$hl&gl=$gl")
                    .header("User-Agent", WEB_UA).header("Accept-Language", "$hl,en;q=0.9")
                    .tag("nexa-fast").build()
                val call = http.newCall(req)
                call.timeout().timeout(10, TimeUnit.SECONDS)
                call.execute().use { r ->
                    val txt = r.body?.string().orEmpty()
                    Regex("\"visitorData\":\"([^\"]+)\"").find(txt)?.groupValues?.get(1)?.let { vd ->
                        visitorData = vd; visitorAt = System.currentTimeMillis()
                        prefs?.edit()?.putString("data", vd)?.putLong("at", visitorAt)?.apply()
                    }
                    r.isSuccessful
                }
            }.getOrDefault(false) && AnonCookies.hasVisitorCookie()
        }
        cookieRefresh = d
        d
    }

    private suspend fun post(base: String, endpoint: String, body: JSONObject, ua: String, origin: String? = null, visitor: String? = null,
                             clientId: String? = null, clientVersion: String? = null, timeoutSec: Long = 0): JSONObject {
        try {
            return rawPost(base, endpoint, body, ua, origin, visitor, clientId, clientVersion, timeoutSec)
        } catch (e: java.io.IOException) {
            // 3.0.2: a 403 here is YouTube's bot check for a request with no /
            // stale visitor cookies. Fetch fresh anonymous cookies once and
            // ask again — this is what a browser does and it turns the 403
            // into a normal answer.
            if (e.message != "HTTP 403" || endpoint == "visitor_id") throw e
            if (!runCatching { refreshAnonCookies().await() }.getOrDefault(false)) throw e
            // Put the fresh visitor id in the body too, not only the header.
            visitorData?.let { vd -> runCatching { body.optJSONObject("context")?.optJSONObject("client")?.put("visitorData", vd) } }
            return rawPost(base, endpoint, body, ua, origin, visitorData ?: visitor, clientId, clientVersion, timeoutSec)
        }
    }

    private suspend fun rawPost(base: String, endpoint: String, body: JSONObject, ua: String, origin: String? = null, visitor: String? = null,
                             clientId: String? = null, clientVersion: String? = null, timeoutSec: Long = 0): JSONObject =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                // 2.1.6: tagged fast requests bypass Net.RetryInterceptor (see Net.kt)
                .apply { if (timeoutSec > 0) tag("nexa-fast") }
                .url("$base/youtubei/v1/$endpoint?prettyPrint=false")
                .post(body.toString().toRequestBody(JSON_TYPE))
                .header("User-Agent", ua)
                .header("Content-Type", "application/json")
                .apply { if (origin != null) { header("Origin", origin); header("Referer", "$origin/") } }
                .apply { if (visitor != null) header("X-Goog-Visitor-Id", visitor) }
                .apply { if (clientId != null) { header("X-YouTube-Client-Name", clientId); header("X-YouTube-Client-Version", clientVersion ?: "") } }
                .build()
            val call = http.newCall(req)
            // 2.1.6: per-call timeout (player 8s, visitor 3s) instead of 20s+30s defaults
            if (timeoutSec > 0) call.timeout().timeout(timeoutSec, TimeUnit.SECONDS)
            call.execute().use { r ->
                val txt = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                JSONObject(dropLoneSurrogates(txt))
            }
        }

    // YouTube sometimes cuts a title / description in the middle of an emoji or a "fancy letter" (e.g. \ud835 with
    // its second half missing). Such a half-character shows as a broken box and breaks screen readers, so drop it.
    private val LONE_HIGH = Regex("""\\u[dD][89abAB][0-9a-fA-F]{2}(?!\\u[dD][c-fC-F][0-9a-fA-F]{2})""")
    private val LONE_LOW = Regex("""(?<!\\u[dD][89abAB][0-9a-fA-F]{2})\\u[dD][c-fC-F][0-9a-fA-F]{2}""")
    internal fun dropLoneSurrogates(json: String): String =
        if (!json.contains("\\u")) json else LONE_LOW.replace(LONE_HIGH.replace(json, ""), "")

    private suspend fun web(endpoint: String, timeoutSec: Long = 0, extra: JSONObject.() -> Unit): JSONObject {
        val body = JSONObject().put("context", JSONObject().put("client", client("WEB", WEB_VERSION))).apply(extra)
        return post("https://www.youtube.com", endpoint, body, WEB_UA, "https://www.youtube.com", timeoutSec = timeoutSec)
    }

    private suspend fun remix(endpoint: String, extra: JSONObject.() -> Unit): JSONObject {
        val body = JSONObject().put("context", JSONObject().put("client", client("WEB_REMIX", REMIX_VERSION))).apply(extra)
        return post("https://music.youtube.com", endpoint, body, WEB_UA, "https://music.youtube.com")
    }

    // ---------------------------------------------------------------- player
    /** One player client: its context JSON and the User-Agent its stream URLs must be fetched with. */
    private class PlayerClient(val name: String, val ua: String, val id: String, val version: String, val ctx: () -> JSONObject)

    private const val IOS_VERSION = "21.26.4"
    const val IOS_UA = "com.google.ios.youtube/$IOS_VERSION (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    private const val VISION_VERSION = "1.02"
    const val VISION_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    private const val PRODUCER_VERSION = "0.147.945"
    const val PRODUCER_UA = "com.google.ios.youtubeproducer/$PRODUCER_VERSION (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

    /**
     * Tried in order. Checked 2026-11-28: VISIONOS and IOS_PRODUCER give direct, un-ciphered
     * stream URLs that play to the very end without any attestation token (full-range reads
     * verified). The old ANDROID_VR / ANDROID clients are now refused with HTTP 403 on every
     * format, so they are no longer used. IOS is kept last for live streams (HLS).
     */
    private val playerClients = listOf(
        PlayerClient("VISIONOS", VISION_UA, "101", VISION_VERSION) {
            client("VISIONOS", VISION_VERSION).apply {
                put("deviceMake", "Apple"); put("deviceModel", "RealityDevice17,1"); put("userAgent", VISION_UA)
                put("osName", "visionOS"); put("osVersion", "26.5.23O471")
            }
        },
        // Also covers "made for kids" videos, which VISIONOS refuses. H.264 + AAC only.
        PlayerClient("IOS_PRODUCER", PRODUCER_UA, "92", PRODUCER_VERSION) {
            client("IOS_PRODUCER", PRODUCER_VERSION).apply {
                put("deviceMake", "Apple"); put("deviceModel", "iPhone16,2"); put("userAgent", PRODUCER_UA)
                put("osName", "iPhone"); put("osVersion", "18.3.2.22D82")
            }
        },
        PlayerClient("IOS", IOS_UA, "5", IOS_VERSION) {
            client("IOS", IOS_VERSION).apply {
                put("deviceMake", "Apple"); put("deviceModel", "iPhone16,2"); put("userAgent", IOS_UA)
                put("osName", "iPhone"); put("osVersion", "18.3.2.22D82")
            }
        },
    )
    val playerClientCount get() = playerClients.size

    /** Anonymous visitor id (like a fresh browser cookie). YouTube bot-checks player requests without one.
     *  2.1.6: persisted with its timestamp (reused <3h), prefetched at app start,
     *  in-flight fetches deduped, and a normal wait capped at ~1.5s (proceed
     *  with the stale id / none) so the first video does not wait on visitor_id.
     *  A failed/empty fetch never stamps visitorAt. */
    @Volatile private var visitorData: String? = null
    @Volatile private var visitorAt = 0L
    @Volatile private var prefs: android.content.SharedPreferences? = null
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val visitorLock = Any()
    private var visitorInFlight: Deferred<String?>? = null

    /** Called from NexaApp.onCreate: load the saved visitor id and prefetch a fresh one if stale. */
    fun init(context: Context) {
        val p = context.getSharedPreferences("nexatube_visitor", Context.MODE_PRIVATE)
        prefs = p
        visitorData = p.getString("data", null)
        visitorAt = p.getLong("at", 0L)
        AnonCookies.init(context)
        // 3.0.2: warm the anonymous visitor cookies during the splash, so
        // Home is already arranged when the splash ends. Refresh when they
        // are missing or older than 6 hours.
        val cookiesStale = !AnonCookies.hasVisitorCookie() ||
            System.currentTimeMillis() - AnonCookies.savedAt >= 6 * 3600_000L
        if (cookiesStale || visitorData == null || System.currentTimeMillis() - visitorAt >= 3 * 3600_000L) {
            bgScope.launch {
                if (cookiesStale) runCatching { refreshAnonCookies().await() }
                if (visitorData == null || System.currentTimeMillis() - visitorAt >= 3 * 3600_000L) fetchVisitor()
            }
        }
    }

    private fun fetchVisitor(): Deferred<String?> = synchronized(visitorLock) {
        visitorInFlight?.let { if (it.isActive) return it }
        val d = bgScope.async {
            val data = runCatching {
                web("visitor_id", timeoutSec = 3) {}.obj("responseContext")?.str("visitorData")
            }.getOrNull()
            if (data != null) {
                visitorData = data; visitorAt = System.currentTimeMillis()
                prefs?.edit()?.putString("data", data)?.putLong("at", visitorAt)?.apply()
            }
            visitorData
        }
        visitorInFlight = d
        d
    }

    private suspend fun visitor(fresh: Boolean = false): String? {
        if (!fresh) visitorData?.let { if (System.currentTimeMillis() - visitorAt < 3 * 3600_000L) return it }
        val d = fetchVisitor()
        // Bot-check retry waits for the fresh id (3s HTTP cap); a normal start
        // waits at most ~1.5s, then proceeds with the stale id or none.
        return if (fresh) runCatching { d.await() }.getOrNull() ?: visitorData
        else withTimeoutOrNull(1_500L) { runCatching { d.await() }.getOrNull() } ?: visitorData
    }

    private fun isBotCheck(reason: String?) = reason != null && (reason.contains("bot", true) || reason.contains("Sign in", true))

    /**
     * Resolves playable streams. [startClient] lets the player skip clients whose
     * URLs already failed mid-stream (it retries with the next client).
     */
    // 2.1.6: last client that returned playable streams this session; start
    // there next time (wrapping). startClient is an offset into that order.
    @Volatile private var lastGoodClient = 0
    // 2.1.6: StreamInfo cache per video (~10 min); bypassed when advancing
    // clients after a media failure (startClient > 0).
    private val streamCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, StreamInfo>>()

    suspend fun player(videoId: String, startClient: Int = 0): StreamInfo {
        if (startClient == 0) streamCache[videoId]?.let { (at, info) ->
            if (System.currentTimeMillis() - at < 10 * 60_000L) return info
        }
        var firstError: String? = null
        var vd = visitor()
        // 2.1.6: at most ONE fresh-visitor retry per player() call, bot-check only.
        var freshUsed = false
        val order = playerClients.indices.map { (lastGoodClient + it) % playerClients.size }
        for (idx in order.drop(startClient.coerceIn(0, order.size - 1))) {
            val pc = playerClients[idx]
            for (attempt in 0..1) {
                val ctx = pc.ctx().apply { if (vd != null) put("visitorData", vd) }
                val body = JSONObject()
                    .put("context", JSONObject().put("client", ctx))
                    .put("videoId", videoId)
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true)
                val j = try {
                    post("https://www.youtube.com", "player", body, pc.ua, visitor = vd, clientId = pc.id, clientVersion = pc.version, timeoutSec = 8)
                } catch (e: java.io.IOException) {
                    if (firstError == null) firstError = e.message; break
                }
                val status = j.obj("playabilityStatus")
                val st = status?.str("status")
                if (st != "OK") {
                    val reason = status?.str("reason") ?: st ?: "UNPLAYABLE"
                    // A bot check is tied to the visitor id: get a fresh one and ask again once.
                    if (!freshUsed && isBotCheck(reason)) { freshUsed = true; vd = visitor(fresh = true); continue }
                    if (firstError == null) firstError = reason
                    if (st == "ERROR") throw StreamException(reason)
                    break
                }
                val sd = j.obj("streamingData")
                val hasDirect = (sd?.optJSONArray("adaptiveFormats").objects() + sd?.optJSONArray("formats").objects()).any { it.has("url") } ||
                    sd?.has("hlsManifestUrl") == true
                if (!hasDirect) { if (firstError == null) firstError = "No direct streams"; break }
                lastGoodClient = idx
                val info = parsePlayer(j, videoId, pc.ua)
                streamCache[videoId] = System.currentTimeMillis() to info
                if (streamCache.size > 30) streamCache.keys.firstOrNull()?.let { streamCache.remove(it) }
                return info
            }
        }
        throw StreamException(firstError ?: "UNPLAYABLE")
    }

    private fun range(o: JSONObject?): LongRange? {
        val a = o?.optString("start")?.toLongOrNull() ?: return null
        val b = o.optString("end").toLongOrNull() ?: return null
        return if (b >= a) a..b else null
    }

    private fun parsePlayer(j: JSONObject, videoId: String, ua: String): StreamInfo {
        val vd = j.optJSONObject("videoDetails") ?: JSONObject()
        val sd = j.optJSONObject("streamingData") ?: JSONObject()
        val formats = mutableListOf<StreamFormat>()
        fun add(arr: JSONArray?, adaptive: Boolean) {
            for (f in arr.objects()) {
                val url = f.str("url") ?: continue // ciphered formats are skipped
                val mime = f.optString("mimeType")
                val audio = mime.startsWith("audio/")
                formats += StreamFormat(
                    itag = f.optInt("itag"), url = url, mime = mime,
                    width = f.optInt("width"), height = f.optInt("height"), fps = f.optInt("fps"),
                    bitrate = f.optInt("bitrate"),
                    contentLength = f.optString("contentLength").toLongOrNull() ?: 0L,
                    audioOnly = audio, videoOnly = adaptive && !audio,
                    qualityLabel = f.str("qualityLabel"),
                    audioTrackId = f.optJSONObject("audioTrack")?.str("id"),
                    audioTrackName = f.optJSONObject("audioTrack")?.str("displayName"),
                    audioIsDefault = f.optJSONObject("audioTrack")?.optBoolean("audioIsDefault", true) ?: true,
                    initRange = range(f.optJSONObject("initRange")),
                    indexRange = range(f.optJSONObject("indexRange")),
                    codecs = Regex("codecs=\"([^\"]+)\"").find(mime)?.groupValues?.get(1).orEmpty(),
                    approxDurationMs = f.optString("approxDurationMs").toLongOrNull() ?: 0L,
                    isDrc = f.optBoolean("isDrc"),
                )
            }
        }
        add(sd.optJSONArray("formats"), false)
        add(sd.optJSONArray("adaptiveFormats"), true)
        val caps = j.obj("captions", "playerCaptionsTracklistRenderer")?.optJSONArray("captionTracks").objects().mapNotNull {
            val u = it.str("baseUrl") ?: return@mapNotNull null
            CaptionTrack(u, it.optString("languageCode"), it.optJSONObject("name").text() ?: it.optString("languageCode"), it.optString("kind") == "asr")
        }
        val id = vd.str("videoId") ?: videoId
        return StreamInfo(
            id = id,
            title = vd.optString("title"),
            author = vd.optString("author"),
            channelId = vd.str("channelId"),
            lengthSec = vd.optString("lengthSeconds").toIntOrNull() ?: 0,
            viewCount = vd.optString("viewCount").toLongOrNull() ?: 0L,
            description = vd.optString("shortDescription"),
            keywords = vd.optJSONArray("keywords")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
            thumbnail = bestThumb(vd.obj("thumbnail")?.optJSONArray("thumbnails")) ?: thumbFor(id),
            formats = formats,
            captions = caps,
            isLive = vd.optBoolean("isLive") || (vd.optBoolean("isLiveContent") && sd.has("hlsManifestUrl")),
            hlsUrl = sd.str("hlsManifestUrl"),
            userAgent = ua,
        )
    }

    // ---------------------------------------------------------------- search
    // 2.2.6: search used ONE WEB request with 20s+30s timeouts and network retries,
    // then SearchScreen asked the SAME search again for playlists — on the owner's
    // network that surfaced as HTTP 403 / very long loading. Now WEB and MWEB race
    // (first good answer wins, 8s cap, no retry-storm), ANDROID/TV are fallbacks if
    // both refuse, playlists come from the same response, and repeat searches are
    // served from a 10-minute cache / one shared in-flight request.
    private class SearchClient(val key: String, val name: String, val version: String, val ua: String, val id: String?)
    private val searchClients = listOf(
        SearchClient("web", "WEB", WEB_VERSION, WEB_UA, "1"),
        SearchClient("mweb", "MWEB", WEB_VERSION, "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36", "2"),
        SearchClient("android", "ANDROID", "20.51.39", "com.google.android.youtube/20.51.39 (Linux; U; Android 14) gzip", "3"),
        SearchClient("tv", "TVHTML5", "7.20251217.19.00", "Mozilla/5.0 (SMART-TV; Linux; Tizen 7.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.0.0 TV Safari/537.36", "7"),
    )
    private val searchCache = java.util.concurrent.ConcurrentHashMap<String, Triple<Long, Page<VideoItem>, List<PlaylistItem>>>()
    private val searchInFlight = java.util.concurrent.ConcurrentHashMap<String, Deferred<Page<VideoItem>>>()

    private suspend fun searchWith(c: SearchClient, query: String, token: String?, filter: SearchFilter = SearchFilter.ALL): JSONObject {
        // 3.0.1: a stale visitor id gets refused (403) again and again; refresh it first.
        val vd = visitor()
        val ctx = client(c.name, c.version).apply { if (vd != null) put("visitorData", vd) }
        val body = JSONObject().put("context", JSONObject().put("client", ctx))
            .apply {
                if (token != null) put("continuation", token) // the token already carries the filter
                else {
                    put("query", query)
                    // Search filter chip (Today / Long videos / Shorts / Live …):
                    // YouTube's own filter value, so YouTube returns only matches.
                    filter.params?.let { put("params", it) }
                }
            }
        return post("https://www.youtube.com", "search", body, c.ua, "https://www.youtube.com",
            visitor = vd, clientId = c.id, clientVersion = c.version, timeoutSec = 8)
    }

    private fun searchPage(c: SearchClient, j: JSONObject): Page<VideoItem> {
        val items = parseVideoList(j)
        if (items.isEmpty()) throw java.io.IOException("empty search")
        val cont = findContinuation(j)?.let { c.key + ":" + it }
        return Page(items, cont)
    }

    suspend fun search(query: String, continuation: String? = null, filter: SearchFilter = SearchFilter.ALL): Page<VideoItem> {
        val q = query.trim()
        if (continuation == null) {
            val cacheKey = searchCacheKey(q, filter)
            searchCache[cacheKey]?.let { (at, page, _) ->
                if (System.currentTimeMillis() - at < 10 * 60_000L) return page
            }
            searchInFlight[cacheKey]?.let { if (it.isActive) return it.await() }
            val d = bgScope.async { searchUncached(q, null, filter) }
            searchInFlight[cacheKey] = d
            try { return d.await() } finally { searchInFlight.remove(cacheKey, d) }
        }
        return searchUncached(q, continuation, filter)
    }

    /** Cache is per query AND filter: "news" (All) and "news" (Live) are different pages. */
    private fun searchCacheKey(query: String, filter: SearchFilter) = query.lowercase() + "|" + filter.name

    private suspend fun searchUncached(query: String, continuation: String?, filter: SearchFilter = SearchFilter.ALL): Page<VideoItem> {
        if (continuation != null) {
            val key = continuation.substringBefore(':', "web")
            val token = continuation.substringAfter(':', continuation)
            val first = searchClients.firstOrNull { it.key == key } ?: searchClients[0]
            var last: Exception? = null
            for (c in listOf(first) + searchClients.filter { it != first }) {
                try { return searchPage(c, searchWith(c, query, if (c == first) token else null, filter)) }
                catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; last = e }
            }
            throw last ?: java.io.IOException("HTTP 403")
        }
        // Race the two lightest clients; fall back to the heavier ones only on refusal.
        val raced: Pair<SearchClient, JSONObject>? = coroutineScope {
            val jobs = searchClients.take(2).map { c -> async { runCatching { c to searchWith(c, query, null, filter) } } }
            var got: Pair<SearchClient, JSONObject>? = null
            val pending = jobs.toMutableList()
            while (pending.isNotEmpty() && got == null) {
                val done = select { pending.forEach { j -> j.onAwait { it to j } } }
                pending.remove(done.second)
                val r = done.first.getOrNull()
                if (r != null && parseVideoList(r.second).isNotEmpty()) got = r
            }
            jobs.forEach { it.cancel() }
            got
        }
        if (raced != null) {
            val page = searchPage(raced.first, raced.second)
            searchCache[searchCacheKey(query, filter)] = Triple(System.currentTimeMillis(), page, parseSearchPlaylists(raced.second))
            if (searchCache.size > 30) searchCache.keys.firstOrNull()?.let { searchCache.remove(it) }
            return page
        }
        var last: Exception? = null
        for (c in searchClients.drop(2)) {
            try {
                val j = searchWith(c, query, null, filter); val page = searchPage(c, j)
                searchCache[searchCacheKey(query, filter)] = Triple(System.currentTimeMillis(), page, parseSearchPlaylists(j))
                return page
            } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; last = e }
        }
        // One last try with a fresh visitor id (bot-check 403 is tied to it).
        visitor(fresh = true)
        try {
            val j = searchWith(searchClients[0], query, null, filter); val page = searchPage(searchClients[0], j)
            searchCache[searchCacheKey(query, filter)] = Triple(System.currentTimeMillis(), page, parseSearchPlaylists(j))
            return page
        } catch (e: Exception) {
            // 3.0.2 last resort: the ordinary results page. Proven live
            // 2026-12-29 — it answers 200 with videos even while every
            // InnerTube client is bot-checked with 403.
            val j = htmlInitialData(
                "https://www.youtube.com/results?search_query=" +
                    java.net.URLEncoder.encode(query, "UTF-8") + "&hl=$hl&gl=$gl" +
                    (filter.params?.let { "&sp=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
            ) ?: throw last ?: e
            val page = searchPage(searchClients[0], j)
            searchCache[searchCacheKey(query, filter)] = Triple(System.currentTimeMillis(), page, parseSearchPlaylists(j))
            return page
        }
    }

    /** GET a youtube.com page and return its ytInitialData JSON (null on any failure). */
    private suspend fun htmlInitialData(url: String): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(url)
                .header("User-Agent", WEB_UA).header("Accept-Language", "$hl,en;q=0.9")
                .tag("nexa-fast").build()
            val call = http.newCall(req)
            call.timeout().timeout(15, TimeUnit.SECONDS)
            call.execute().use { r ->
                if (!r.isSuccessful) return@use null
                extractInitialData(r.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    /** Balanced-brace extraction of `var ytInitialData = {…};` from a page. */
    internal fun extractInitialData(html: String): JSONObject? {
        val marker = html.indexOf("ytInitialData")
        if (marker < 0) return null
        val start = html.indexOf('{', marker)
        if (start < 0) return null
        var depth = 0; var inStr = false; var esc = false
        for (i in start until html.length) {
            val c = html[i]
            when {
                esc -> esc = false
                inStr && c == '\\' -> esc = true
                c == '"' -> inStr = !inStr
                !inStr && c == '{' -> depth++
                !inStr && c == '}' -> { depth--; if (depth == 0) return runCatching { JSONObject(html.substring(start, i + 1)) }.getOrNull() }
            }
        }
        return null
    }

    private fun parseSearchPlaylists(j: JSONObject): List<PlaylistItem> {
        val out = LinkedHashMap<String, PlaylistItem>()
        findAll(j, "lockupViewModel").forEach { v ->
            if (v.optString("contentType") != "LOCKUP_CONTENT_TYPE_PLAYLIST") return@forEach
            val id = v.str("contentId") ?: return@forEach
            val title = v.obj("metadata", "lockupMetadataViewModel")?.obj("title")?.str("content") ?: return@forEach
            val img = v.optJSONObject("contentImage")
            val thumb = findFirstObj(img, "primaryThumbnail")?.let { findFirstObj(it, "image") }?.optJSONArray("sources")?.let { bestThumb(it) }
                ?: findFirstObj(img, "image")?.optJSONArray("sources")?.let { bestThumb(it) }
            val count = findAll(img, "thumbnailBadgeViewModel").mapNotNull { it.str("text") }.firstOrNull()
            out.putIfAbsent(id, PlaylistItem(id, title, thumb, count))
        }
        findAll(j, "playlistRenderer").forEach { r ->
            val id = r.str("playlistId") ?: return@forEach
            out.putIfAbsent(id, PlaylistItem(id, r.optJSONObject("title").text() ?: return@forEach,
                bestThumb(r.obj("thumbnails")?.optJSONArray("thumbnails") ?: r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")),
                r.optJSONObject("videoCountText").text() ?: r.str("videoCount")?.let { "$it videos" }))
        }
        return out.values.take(8)
    }

    /**
     * 2.1.0: playlists in search results, shown like YouTube (tap = open playlist, Play all).
     * Parsed from the same search response (lockup / playlist renderers); best-effort — an
     * empty list simply shows no playlist shelf.
     */
    suspend fun searchPlaylists(query: String): List<PlaylistItem> {
        // 2.2.6: parsed from the search response itself (see searchCache) — no second request.
        searchCache[searchCacheKey(query.trim(), SearchFilter.ALL)]?.let { return it.third }
        runCatching { search(query) }
        return searchCache[searchCacheKey(query.trim(), SearchFilter.ALL)]?.third ?: emptyList()
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("suggestqueries-clients6.youtube.com")
            .addPathSegments("complete/search").addQueryParameter("client", "youtube")
            .addQueryParameter("ds", "yt").addQueryParameter("hl", hl).addQueryParameter("q", query).build()
        runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", WEB_UA).tag("nexa-fast").build()).also { it.timeout().timeout(3, TimeUnit.SECONDS) }.execute().use { r ->
                val t = r.body?.string().orEmpty()
                val start = t.indexOf('['); val end = t.lastIndexOf(']')
                if (start < 0 || end <= start) return@use emptyList()
                val arr = JSONArray(t.substring(start, end + 1)).optJSONArray(1) ?: return@use emptyList()
                (0 until arr.length()).mapNotNull { arr.optJSONArray(it)?.optString(0) }.filter { it.isNotBlank() }.take(8)
            }
        }.getOrDefault(emptyList())
    }

    // ------------------------------------------------------------ watch/next
    // 2.1.6: dedupe next/related — watch extras and queue fill share one
    // promise per video (reused 5 minutes).
    private val nextCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Deferred<WatchExtras>>>()

    /**
     * 3.0.1: related / channel requests used ONE WEB request with no cap and no
     * fallback, while search already raced clients. When YouTube refused WEB
     * (403, the owner's network most of the time) Home came back empty and showed
     * "Couldn't load" although the internet was fine. Now the same clients as
     * search are tried in turn (WEB, then MWEB — its videoWithContextRenderer
     * rows parse the same way), each capped at 8s, with a fresh visitor id, and
     * an answer with no videos counts as a refusal so the next client is tried.
     */
    private suspend fun feedPost(endpoint: String, htmlUrl: String? = null, extra: JSONObject.() -> Unit): JSONObject {
        var last: Exception? = null
        for (c in searchClients.take(2)) {
            try {
                val vd = visitor()
                val ctx = client(c.name, c.version).apply { if (vd != null) put("visitorData", vd) }
                val body = JSONObject().put("context", JSONObject().put("client", ctx)).apply(extra)
                val j = post("https://www.youtube.com", endpoint, body, c.ua, "https://www.youtube.com",
                    visitor = vd, clientId = c.id, clientVersion = c.version, timeoutSec = 8)
                if (parseVideoList(j).isEmpty()) throw java.io.IOException("empty $endpoint")
                return j
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                last = e
            }
        }
        // 3.0.2: same last resort as search — the ordinary watch/channel page.
        if (htmlUrl != null) {
            htmlInitialData(htmlUrl)?.let { j ->
                if (parseVideoList(j).isNotEmpty()) return j
            }
        }
        throw last ?: java.io.IOException("HTTP 403")
    }

    suspend fun next(videoId: String): WatchExtras {
        val nowMs = System.currentTimeMillis()
        nextCache[videoId]?.let { (at, d) -> if (nowMs - at < 5 * 60_000L) return d.await() }
        val d = bgScope.async { nextOnce(videoId) }
        nextCache[videoId] = nowMs to d
        if (nextCache.size > 30) nextCache.keys.firstOrNull()?.let { nextCache.remove(it) }
        return try { d.await() } catch (e: Exception) { nextCache.remove(videoId); throw e }
    }

    private suspend fun nextOnce(videoId: String): WatchExtras {
        val j = feedPost("next", "https://www.youtube.com/watch?v=$videoId&hl=$hl&gl=$gl") { put("videoId", videoId) }
        val related = parseVideoList(j).filter { it.id != videoId }
        val owner = findFirstObj(j, "videoOwnerRenderer")
        val primary = findFirstObj(j, "videoPrimaryInfoRenderer")
        return WatchExtras(
            related = related,
            channelAvatar = bestThumb(owner?.obj("thumbnail")?.optJSONArray("thumbnails")),
            subscribersText = owner?.optJSONObject("subscriberCountText").text(),
            publishedText = primary?.optJSONObject("relativeDateText").text() ?: primary?.optJSONObject("dateText").text(),
            title = primary?.optJSONObject("title").text(),
            channelName = owner?.optJSONObject("title").text(),
            channelId = findFirstObj(owner, "browseEndpoint")?.str("browseId"),
            comments = runCatching { CommentParser.watchEntry(j) }.getOrNull(),
        )
    }

    // ------------------------------------------------------------- comments (1.0.6)
    /**
     * One WEB request as the signed-in user — exactly the same cookie + SAPISIDHASH headers as the
     * account feeds ([accountBrowse]). Only goes to youtube.com.
     */
    private suspend fun accountPost(cookie: String, endpoint: String, body: JSONObject, referer: String): JSONObject = withContext(Dispatchers.IO) {
        val jar = cookie.split(';').mapNotNull { c -> c.trim().split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        val auth = sidAuthorization(jar, "https://www.youtube.com") ?: throw NotSignedInException()
        body.put("context", JSONObject().put("client", client("WEB", WEB_VERSION)))
        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .header("User-Agent", WEB_UA).header("Content-Type", "application/json")
            .header("Origin", "https://www.youtube.com").header("Referer", referer)
            .header("X-Origin", "https://www.youtube.com").header("Cookie", cookie).header("Authorization", auth())
            .header("X-Goog-AuthUser", "0").header("X-Youtube-Bootstrap-Logged-In", "true")
            .header("X-YouTube-Client-Name", "1").header("X-YouTube-Client-Version", WEB_VERSION)
            .build()
        http.newCall(req).execute().use { r ->
            val txt = r.body?.string().orEmpty()
            if (r.code == 401) throw NotSignedInException()
            if (!r.isSuccessful) {
                // YouTube explains refusals (e.g. comment too long) in error.message
                val msg = runCatching { JSONObject(txt).optJSONObject("error")?.optString("message") }.getOrNull()
                if (r.code == 403 && msg.isNullOrBlank()) throw NotSignedInException()
                throw CommentPostException(if (!msg.isNullOrBlank()) msg else "HTTP ${r.code}")
            }
            JSONObject(txt)
        }
    }

    /**
     * A page of comments (or of one comment's replies) for [token]. With [cookie] (signed in) the
     * page also carries the parameters needed to post a comment / reply.
     */
    suspend fun comments(videoId: String, token: String, cookie: String?): CommentPage {
        val j = if (cookie != null) {
            try { accountPost(cookie, "next", JSONObject().put("continuation", token), "https://www.youtube.com/watch?v=$videoId") }
            catch (e: NotSignedInException) { web("next") { put("continuation", token) } }
        } else web("next") { put("continuation", token) }
        return CommentParser.page(j)
    }

    /** Posts a new comment as the signed-in user. Returns the new comment (or null if YouTube sent none back). */
    suspend fun postComment(videoId: String, cookie: String, createParams: String, text: String): Comment? {
        val j = accountPost(cookie, "comment/create_comment", JSONObject().put("createCommentParams", createParams).put("commentText", text), "https://www.youtube.com/watch?v=$videoId")
        CommentParser.checkPostResult(j)
        return CommentParser.posted(j)
    }

    /** Posts a reply to a comment as the signed-in user. */
    suspend fun postReply(videoId: String, cookie: String, replyParams: String, text: String): Comment? {
        val j = accountPost(cookie, "comment/create_comment_reply", JSONObject().put("createReplyParams", replyParams).put("commentText", text), "https://www.youtube.com/watch?v=$videoId")
        CommentParser.checkPostResult(j)
        return CommentParser.posted(j)
    }

    // ------------------------------------------------- 1.0.7: the signed-in account's own profile
    /**
     * Name, @handle and profile picture of the signed-in account — the avatar menu youtube.com shows
     * at the top right (`account/account_menu` → `activeAccountHeaderRenderer`). Same cookie +
     * SAPISIDHASH request as the other account calls; only goes to youtube.com.
     */
    suspend fun accountProfile(cookie: String): AccountProfile? {
        // Owner report: profile showed only "Google" — the name/photo fetch
        // must not give up on one refused/empty answer. Try the themed body,
        // then a plain body, before returning null.
        var last: Exception? = null
        for (body in listOf(
            JSONObject().put("deviceTheme", "DEVICE_THEME_SUPPORTED").put("userInterfaceTheme", "USER_INTERFACE_THEME_DARK"),
            JSONObject(),
        )) {
            try {
                val j = accountPost(cookie, "account/account_menu", body, "https://www.youtube.com/")
                if (isLoggedOut(j)) throw NotSignedInException()
                parseAccountProfile(j)?.let { return it }
            } catch (e: Exception) { if (e is NotSignedInException) throw e; last = e }
        }
        if (last != null) throw last
        return null
    }

    /** Pure JSON (unit-tested in OfflineTest). Accepts every header shape
     *  youtube.com has used: simpleText / runs / content, thumbnails / sources. */
    fun parseAccountProfile(j: JSONObject): AccountProfile? {
        val h = findFirstObj(j, "activeAccountHeaderRenderer")
            ?: findFirstObj(j, "googleAccountHeaderRenderer")
            ?: findFirstObj(j, "accountHeaderRenderer") ?: return null
        fun field(vararg keys: String): String? = keys.firstNotNullOfOrNull { k ->
            val o = h.optJSONObject(k)
            (o.text() ?: o?.optString("content")?.takeIf { it.isNotBlank() }
                ?: h.optString(k).takeIf { it.isNotBlank() })?.trim()?.takeIf { it.isNotEmpty() }
        }
        val name = field("accountName", "name", "title") ?: return null
        val handle = field("channelHandle", "handle")
        val email = field("email", "accountEmail")
        val photo = bestThumb(h.obj("accountPhoto")?.optJSONArray("thumbnails"))
            ?: bestThumb(h.obj("accountPhoto")?.optJSONArray("sources"))
            ?: bestThumb(findFirstObj(h, "avatarViewModel")?.obj("image")?.optJSONArray("sources"))
            ?: h.optString("accountPhoto").takeIf { it.startsWith("http") }
        return AccountProfile(name, handle, photo?.let { if (it.startsWith("//")) "https:$it" else it }, email)
    }

    // --------------------------------------------------------------- channel
    suspend fun channel(channelId: String, continuation: String? = null, shorts: Boolean = false): Pair<ChannelItem?, Page<VideoItem>> {
        val j = try {
            feedPost("browse", if (continuation == null)
                "https://www.youtube.com/channel/$channelId/${if (shorts) "shorts" else "videos"}?hl=$hl&gl=$gl" else null) {
                if (continuation != null) put("continuation", continuation)
                else { put("browseId", channelId); put("params", if (shorts) CHANNEL_SHORTS else CHANNEL_VIDEOS) }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException || continuation == null) throw e
            // A continuation token from one client can be refused by the other: start the tab over.
            feedPost("browse", "https://www.youtube.com/channel/$channelId/${if (shorts) "shorts" else "videos"}?hl=$hl&gl=$gl") { put("browseId", channelId); put("params", if (shorts) CHANNEL_SHORTS else CHANNEL_VIDEOS) }
        }
        var info: ChannelItem? = null
        if (continuation == null) {
            val meta = findFirstObj(j, "channelMetadataRenderer")
            val header = findFirstObj(j, "pageHeaderViewModel")
            val name = meta?.str("title") ?: header?.obj("title", "dynamicTextViewModel", "text")?.str("content") ?: ""
            val avatar = bestThumb(meta?.obj("avatar")?.optJSONArray("thumbnails"))
                ?: findFirstObj(header, "avatarViewModel")?.obj("image")?.optJSONArray("sources")?.let { bestThumb(it) }
            var subs: String? = null
            header?.let { h ->
                val parts = mutableListOf<String>()
                fun collect(n: Any?) {
                    when (n) {
                        is JSONObject -> { n.optJSONObject("text")?.str("content")?.let { parts += it }; n.keys().forEach { collect(n.opt(it)) } }
                        is JSONArray -> for (i in 0 until n.length()) collect(n.opt(i))
                    }
                }
                collect(h.obj("metadata"))
                subs = parts.firstOrNull { it.contains("subscriber", true) || it.contains("সাবস্ক্রাইবার") }
            }
            info = ChannelItem(channelId, name, avatar, subs)
            header?.let { h -> channelHeaders[channelId] = parseChannelHeader(h) }
        }
        val items = parseVideoList(j).map { if (it.channel.isEmpty() && info != null) it.copy(channel = info!!.name, channelId = channelId) else it }
        return info to Page(items, findContinuation(j))
    }

    /** 1.0.11: banner / @handle / video count of each channel page opened (read from the same browse response). */
    val channelHeaders = java.util.concurrent.ConcurrentHashMap<String, ChannelHeader>()

    private fun parseChannelHeader(h: JSONObject): ChannelHeader {
        val parts = mutableListOf<String>()
        fun collect(n: Any?) {
            when (n) {
                is JSONObject -> { n.optJSONObject("text")?.str("content")?.let { parts += it }; n.keys().forEach { collect(n.opt(it)) } }
                is JSONArray -> for (i in 0 until n.length()) collect(n.opt(i))
            }
        }
        collect(h.obj("metadata"))
        val banner = findFirstObj(h.optJSONObject("banner"), "imageBannerViewModel")?.obj("image")?.optJSONArray("sources")?.let { bestThumb(it) }
        return ChannelHeader(
            handle = parts.firstOrNull { it.startsWith("@") },
            videos = parts.firstOrNull { it.contains("video", true) || it.contains("ভিডিও") },
            banner = banner,
        )
    }

    /** 1.0.11: the channel's playlists (Playlists tab), with continuation paging. */
    suspend fun channelPlaylists(channelId: String, continuation: String? = null): Page<PlaylistItem> {
        val j = web("browse") {
            if (continuation != null) put("continuation", continuation)
            else { put("browseId", channelId); put("params", CHANNEL_PLAYLISTS) }
        }
        val out = LinkedHashMap<String, PlaylistItem>()
        findAll(j, "lockupViewModel").forEach { v ->
            if (v.optString("contentType") != "LOCKUP_CONTENT_TYPE_PLAYLIST") return@forEach
            val id = v.str("contentId") ?: return@forEach
            val title = v.obj("metadata", "lockupMetadataViewModel")?.obj("title")?.str("content") ?: return@forEach
            val img = v.optJSONObject("contentImage")
            val thumb = findFirstObj(img, "primaryThumbnail")?.let { findFirstObj(it, "image") }?.optJSONArray("sources")?.let { bestThumb(it) }
                ?: findFirstObj(img, "image")?.optJSONArray("sources")?.let { bestThumb(it) }
            val count = findAll(img, "thumbnailBadgeViewModel").mapNotNull { it.str("text") }.firstOrNull()
            out.putIfAbsent(id, PlaylistItem(id, title, thumb, count))
        }
        // old renderer (some channels / regions)
        findAll(j, "gridPlaylistRenderer").forEach { r ->
            val id = r.str("playlistId") ?: return@forEach
            out.putIfAbsent(id, PlaylistItem(id, r.optJSONObject("title").text() ?: return@forEach,
                bestThumb(r.obj("thumbnail")?.optJSONArray("thumbnails") ?: findFirstObj(r.optJSONObject("thumbnailRenderer"), "thumbnail")?.optJSONArray("thumbnails")),
                r.optJSONObject("videoCountShortText").text() ?: r.optJSONObject("videoCountText").text()))
        }
        return Page(out.values.toList(), listContinuation(j))
    }

    /** 1.0.11: the videos of a YouTube playlist (browse VL<id>), with continuation paging. */
    suspend fun playlist(playlistId: String, continuation: String? = null): Page<VideoItem> {
        val j = web("browse") {
            if (continuation != null) put("continuation", continuation) else put("browseId", "VL$playlistId")
        }
        val items = LinkedHashMap<String, VideoItem>()
        parseVideoList(j).forEach { items.putIfAbsent(it.id, it) }
        findAll(j, "playlistVideoRenderer").forEach { v -> parseVideoRenderer(v)?.let { items.putIfAbsent(it.id, it) } }
        return Page(items.values.toList(), listContinuation(j))
    }

    /**
     * Continuation of a list page: the token in the LAST element of the list that holds the items
     * (grid / item section / appended items). Other continuation commands on the page (sort menus)
     * return nothing, so they must not be used.
     */
    private fun listContinuation(j: JSONObject): String? {
        val lists = ArrayList<JSONArray>()
        findAll(j, "appendContinuationItemsAction").forEach { it.optJSONArray("continuationItems")?.let(lists::add) }
        findAll(j, "gridRenderer").forEach { it.optJSONArray("items")?.let(lists::add) }
        findAll(j, "itemSectionRenderer").forEach { it.optJSONArray("contents")?.let(lists::add) }
        findAll(j, "richGridRenderer").forEach { it.optJSONArray("contents")?.let(lists::add) }
        for (arr in lists) {
            if (arr.length() == 0) continue
            val last = arr.optJSONObject(arr.length() - 1) ?: continue
            val c = last.optJSONObject("continuationItemRenderer") ?: last.optJSONObject("continuationItemViewModel") ?: continue
            tokenIn(c)?.let { return it }
        }
        return null
    }

    private fun tokenIn(n: Any?): String? {
        when (n) {
            is JSONObject -> {
                n.optJSONObject("continuationCommand")?.optString("token")?.takeIf { it.isNotEmpty() }?.let { return it }
                val ks = n.keys()
                while (ks.hasNext()) tokenIn(n.opt(ks.next()))?.let { return it }
            }
            is JSONArray -> for (i in 0 until n.length()) tokenIn(n.opt(i))?.let { return it }
        }
        return null
    }

    // ----------------------------------------------------------------- music
    suspend fun musicSearch(query: String): List<VideoItem> {
        // 2.2.6: 8s cap; if the music client refuses (403), fall back to video search.
        val items = runCatching {
            val vd = visitorData
            val ctx = client("WEB_REMIX", REMIX_VERSION).apply { if (vd != null) put("visitorData", vd) }
            val body = JSONObject().put("context", JSONObject().put("client", ctx))
                .put("query", query).put("params", java.net.URLDecoder.decode(SONGS_FILTER, "UTF-8"))
            val j = post("https://music.youtube.com", "search", body, WEB_UA, "https://music.youtube.com",
                visitor = vd, timeoutSec = 8)
            findAll(j, "musicResponsiveListItemRenderer").mapNotNull { parseMusicRow(it) }
        }.getOrDefault(emptyList())
        return items.ifEmpty { search(query).items.map { it.copy(isMusic = true) } }
    }

    suspend fun musicHome(): List<MusicShelf> {
        val j = remix("browse") { put("browseId", "FEmusic_home") }
        return findAll(j, "musicCarouselShelfRenderer").mapNotNull { shelf ->
            val title = shelf.obj("header", "musicCarouselShelfBasicHeaderRenderer")?.optJSONObject("title").text() ?: return@mapNotNull null
            val cards = shelf.optJSONArray("contents").objects().mapNotNull { c ->
                c.optJSONObject("musicTwoRowItemRenderer")?.let { r ->
                    MusicCard(
                        title = r.optJSONObject("title").text() ?: "",
                        subtitle = r.optJSONObject("subtitle").text() ?: "",
                        thumbnail = bestThumb(findFirstObj(r.optJSONObject("thumbnailRenderer"), "thumbnail")?.optJSONArray("thumbnails")),
                        videoId = r.obj("navigationEndpoint", "watchEndpoint")?.str("videoId"),
                        browseId = r.obj("navigationEndpoint", "browseEndpoint")?.str("browseId"),
                    )
                } ?: c.optJSONObject("musicResponsiveListItemRenderer")?.let { r ->
                    parseMusicRow(r)?.let { MusicCard(it.title, it.channel, it.thumbnail, it.id, null) }
                }
            }
            if (cards.isEmpty()) null else MusicShelf(title, cards)
        }
    }

    /** Radio / mix queue for a song, or the songs of a playlist (browseId "VL..."/"RD..."/"PL..."). */
    suspend fun musicQueue(videoId: String?, playlistId: String? = null): List<VideoItem> {
        val pl = playlistId?.removePrefix("VL") ?: videoId?.let { "RDAMVM$it" }
        val j = remix("next") {
            if (videoId != null) put("videoId", videoId)
            if (pl != null) put("playlistId", pl)
            put("isAudioOnly", true)
        }
        return findAll(j, "playlistPanelVideoRenderer").mapNotNull { r ->
            val id = r.str("videoId") ?: return@mapNotNull null
            val by = r.optJSONObject("longBylineText").text() ?: r.optJSONObject("shortBylineText").text() ?: ""
            val len = r.optJSONObject("lengthText").text()
            VideoItem(
                id = id, title = r.optJSONObject("title").text() ?: "",
                channel = by.split(" • ").firstOrNull().orEmpty(),
                thumbnail = bestThumb(r.obj("thumbnail")?.optJSONArray("thumbnails")) ?: thumbFor(id),
                durationText = len, durationSec = parseDuration(len), isMusic = true,
                album = by.split(" • ").getOrNull(1),
            )
        }.distinctBy { it.id }
    }

    private fun parseMusicRow(r: JSONObject): VideoItem? {
        val cols = r.optJSONArray("flexColumns").objects().map { it.obj("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text") }
        val id = r.obj("playlistItemData")?.str("videoId")
            ?: findFirstObj(cols.firstOrNull(), "watchEndpoint")?.str("videoId") ?: return null
        val title = cols.firstOrNull().text() ?: return null
        val sub = cols.getOrNull(1)?.optJSONArray("runs").objects().map { it.optString("text") }.filter { it != " • " && it.isNotBlank() }
        val dur = sub.lastOrNull()?.takeIf { it.matches(Regex("""\d+(:\d{2})+""")) }
        val meta = if (dur != null) sub.dropLast(1) else sub
        return VideoItem(
            id = id, title = title,
            channel = meta.firstOrNull().orEmpty(),
            thumbnail = bestThumb(findFirstObj(r.optJSONObject("thumbnail"), "thumbnail")?.optJSONArray("thumbnails"))?.let { upscale(it) } ?: thumbFor(id),
            durationText = dur, durationSec = parseDuration(dur), isMusic = true,
            album = meta.getOrNull(1),
        )
    }

    private fun upscale(url: String) = url.replace(Regex("""=w\d+-h\d+"""), "=w400-h400")

    // --------------------------------------------------------------- parsing
    private fun parseVideoList(root: JSONObject): List<VideoItem> {
        val out = LinkedHashMap<String, VideoItem>()
        findAll(root, "videoRenderer").forEach { v -> parseVideoRenderer(v)?.let { out.putIfAbsent(it.id, it) } }
        findAll(root, "videoWithContextRenderer").forEach { v -> parseVideoRenderer(v)?.let { out.putIfAbsent(it.id, it) } }
        findAll(root, "compactVideoRenderer").forEach { v -> parseVideoRenderer(v)?.let { out.putIfAbsent(it.id, it) } }
        findAll(root, "lockupViewModel").forEach { v -> parseLockup(v)?.let { out.putIfAbsent(it.id, it) } }
        findAll(root, "shortsLockupViewModel").forEach { v -> parseShort(v)?.let { out.putIfAbsent(it.id, it) } }
        findAll(root, "reelItemRenderer").forEach { v ->
            val id = v.str("videoId") ?: return@forEach
            out.putIfAbsent(id, VideoItem(id, v.optJSONObject("headline").text() ?: "", isShort = true,
                viewsText = v.optJSONObject("viewCountText").text()))
        }
        return out.values.toList()
    }

    private fun parseVideoRenderer(v: JSONObject): VideoItem? {
        val id = v.str("videoId") ?: return null
        val len = v.optJSONObject("lengthText").text()
        val owner = v.optJSONObject("ownerText") ?: v.optJSONObject("shortBylineText") ?: v.optJSONObject("longBylineText")
        val live = v.optJSONArray("badges").objects().any { b -> b.obj("metadataBadgeRenderer")?.optString("style")?.contains("LIVE") == true }
        return VideoItem(
            id = id,
            title = v.optJSONObject("title").text() ?: return null,
            channel = owner.text() ?: "",
            channelId = findFirstObj(owner, "browseEndpoint")?.str("browseId"),
            thumbnail = thumbFor(id),
            durationText = len, durationSec = parseDuration(len),
            viewsText = v.optJSONObject("shortViewCountText").text() ?: v.optJSONObject("viewCountText").text(),
            publishedText = v.optJSONObject("publishedTimeText").text(),
            isLive = live || len == null && v.optJSONObject("viewCountText").text()?.contains("watching") == true,
            channelAvatar = bestThumb(findFirstObj(v.optJSONObject("channelThumbnailSupportedRenderers"), "thumbnail")?.optJSONArray("thumbnails"))
                ?: bestThumb(v.obj("channelThumbnail")?.optJSONArray("thumbnails")),
        )
    }

    private fun parseLockup(v: JSONObject): VideoItem? {
        if (v.optString("contentType") != "LOCKUP_CONTENT_TYPE_VIDEO") return null
        val id = v.str("contentId") ?: return null
        val meta = v.obj("metadata", "lockupMetadataViewModel") ?: return null
        val title = meta.obj("title")?.str("content") ?: return null
        val rows = meta.obj("metadata", "contentMetadataViewModel")?.optJSONArray("metadataRows").objects()
            .map { r -> r.optJSONArray("metadataParts").objects().mapNotNull { it.obj("text")?.str("content") } }
        val badge = findFirstObj(v.optJSONObject("contentImage"), "thumbnailBadgeViewModel")?.str("text")
        val channelId = findFirstObj(meta.optJSONObject("image"), "browseEndpoint")?.str("browseId")
        val second = rows.getOrNull(1).orEmpty()
        return VideoItem(
            id = id, title = title,
            channel = rows.firstOrNull()?.firstOrNull().orEmpty(),
            channelId = channelId,
            durationText = badge?.takeIf { it.contains(':') },
            durationSec = parseDuration(badge?.takeIf { it.contains(':') }),
            viewsText = second.getOrNull(0), publishedText = second.getOrNull(1),
            isLive = badge?.equals("LIVE", true) == true,
            channelAvatar = findFirstObj(meta.optJSONObject("image"), "avatarViewModel")?.obj("image")?.optJSONArray("sources")?.let { bestThumb(it) },
        )
    }

    private fun parseShort(v: JSONObject): VideoItem? {
        val id = findFirstObj(v.optJSONObject("onTap"), "reelWatchEndpoint")?.str("videoId")
            ?: v.optString("entityId").removePrefix("shorts-shelf-item-").takeIf { it.length == 11 } ?: return null
        return VideoItem(
            id = id,
            title = v.obj("overlayMetadata", "primaryText")?.str("content") ?: "",
            viewsText = v.obj("overlayMetadata", "secondaryText")?.str("content"),
            thumbnail = "https://i.ytimg.com/vi/$id/oardefault.jpg",
            isShort = true,
        )
    }

    /**
     * Reads the signed-in user's subscribed channels (the list on youtube.com/feed/channels) with
     * the cookies of the Google sign-in done inside NexaTube. Authorisation works exactly like
     * youtube.com itself in a browser: SAPISIDHASH + the 1P / 3P variants, computed from the
     * session cookies. Nothing is sent anywhere except youtube.com.
     */
    suspend fun signedInSubscriptions(cookie: String, onProgress: (Int) -> Unit = {}): List<ChannelItem> = withContext(Dispatchers.IO) {
        val jar = cookie.split(';').mapNotNull { c -> c.trim().split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        val auth = sidAuthorization(jar, "https://www.youtube.com") ?: throw NotSignedInException()
        val out = LinkedHashMap<String, ChannelItem>()
        var cont: String? = null
        var pages = 0
        do {
            val body = JSONObject().put("context", JSONObject().put("client", client("WEB", WEB_VERSION)))
            if (cont == null) body.put("browseId", "FEchannels") else body.put("continuation", cont)
            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
                .post(body.toString().toRequestBody(JSON_TYPE))
                .header("User-Agent", WEB_UA).header("Content-Type", "application/json")
                .header("Origin", "https://www.youtube.com").header("Referer", "https://www.youtube.com/feed/channels")
                .header("X-Origin", "https://www.youtube.com").header("Cookie", cookie).header("Authorization", auth())
                .header("X-Goog-AuthUser", "0").header("X-Youtube-Bootstrap-Logged-In", "true")
                .header("X-YouTube-Client-Name", "1").header("X-YouTube-Client-Version", WEB_VERSION)
                .build()
            val j = http.newCall(req).execute().use { r ->
                if (r.code == 401 || r.code == 403) throw NotSignedInException()
                if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                JSONObject(r.body?.string().orEmpty())
            }
            if (pages == 0 && isLoggedOut(j)) throw NotSignedInException()
            extractChannels(j).forEach { out[it.id] = it }
            onProgress(out.size)
            cont = findContinuation(j)
            pages++
        } while (cont != null && pages < 60)
        out.values.toList()
    }

    // ------------------------------------------------ 1.0.5: signed-in account feeds
    /**
     * One WEB `browse` request as the signed-in user, with exactly the same cookie + SAPISIDHASH
     * headers as [signedInSubscriptions]. Throws [NotSignedInException] when YouTube does not
     * accept the session (expired / signed out).
     */
    private suspend fun accountBrowse(cookie: String, browseId: String, continuation: String?, referer: String): JSONObject = withContext(Dispatchers.IO) {
        val jar = cookie.split(';').mapNotNull { c -> c.trim().split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        val auth = sidAuthorization(jar, "https://www.youtube.com") ?: throw NotSignedInException()
        val body = JSONObject().put("context", JSONObject().put("client", client("WEB", WEB_VERSION)))
        if (continuation != null) body.put("continuation", continuation) else body.put("browseId", browseId)
        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .header("User-Agent", WEB_UA).header("Content-Type", "application/json")
            .header("Origin", "https://www.youtube.com").header("Referer", referer)
            .header("X-Origin", "https://www.youtube.com").header("Cookie", cookie).header("Authorization", auth())
            .header("X-Goog-AuthUser", "0").header("X-Youtube-Bootstrap-Logged-In", "true")
            .header("X-YouTube-Client-Name", "1").header("X-YouTube-Client-Version", WEB_VERSION)
            .build()
        val j = http.newCall(req).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw NotSignedInException()
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            JSONObject(r.body?.string().orEmpty())
        }
        if (continuation == null && isLoggedOut(j)) throw NotSignedInException()
        j
    }

    /**
     * Token of the "load more" item at the end of a feed (continuationItemRenderer →
     * continuationEndpoint → continuationCommand.token). [fallback] also accepts any other
     * continuation in the page (not used for Home, where the topic chips carry their own tokens).
     */
    private fun feedContinuation(j: JSONObject, fallback: Boolean): String? {
        val items = findAll(j, "continuationItemRenderer")
        for (i in items.indices.reversed()) {
            val cir = items[i]
            val ep = cir.optJSONObject("continuationEndpoint") ?: cir.obj("button", "buttonRenderer", "command")
            ep?.optJSONObject("continuationCommand")?.str("token")?.let { return it }
            findFirstObj(ep, "continuationCommand")?.str("token")?.let { return it }
        }
        return if (fallback) findContinuation(j) else null
    }

    /** The signed-in account's personalised Home (youtube.com start page): browseId FEwhat_to_watch. */
    suspend fun accountHome(cookie: String, continuation: String? = null): Page<VideoItem> {
        val j = accountBrowse(cookie, "FEwhat_to_watch", continuation, "https://www.youtube.com/")
        return Page(parseVideoList(j), feedContinuation(j, fallback = false))
    }

    /** The signed-in account's YouTube watch history: browseId FEhistory. */
    suspend fun accountHistory(cookie: String, continuation: String? = null): Page<VideoItem> {
        val j = accountBrowse(cookie, "FEhistory", continuation, "https://www.youtube.com/feed/history")
        return Page(parseVideoList(j), feedContinuation(j, fallback = true))
    }

    /** YouTube marks responses for a request it did not accept as signed in with logged_in = 0. */
    fun isLoggedOut(j: JSONObject): Boolean {
        val stp = j.optJSONObject("responseContext")?.optJSONArray("serviceTrackingParams") ?: return false
        for (i in 0 until stp.length()) {
            val ps = stp.optJSONObject(i)?.optJSONArray("params") ?: continue
            for (k in 0 until ps.length()) {
                val p = ps.optJSONObject(k) ?: continue
                if (p.optString("key") == "logged_in" && p.optString("value") == "0") return true
            }
        }
        return false
    }

    /**
     * Same Authorization value youtube.com sends: "SAPISIDHASH t_h SAPISID1PHASH t_h SAPISID3PHASH t_h",
     * h = SHA-1("t SID origin"). Returns a generator (fresh timestamp per request), or null when
     * the cookies do not belong to a signed-in session.
     */
    fun sidAuthorization(jar: Map<String, String>, origin: String): (() -> String)? {
        val sapisid = jar["SAPISID"] ?: jar["__Secure-3PAPISID"] ?: return null
        val p1 = jar["__Secure-1PAPISID"]
        val p3 = jar["__Secure-3PAPISID"]
        fun one(scheme: String, sid: String, t: Long): String {
            val h = java.security.MessageDigest.getInstance("SHA-1").digest("$t $sid $origin".toByteArray()).joinToString("") { "%02x".format(it) }
            return "$scheme ${t}_$h"
        }
        return {
            val t = System.currentTimeMillis() / 1000
            listOfNotNull(one("SAPISIDHASH", sapisid, t), p1?.let { one("SAPISID1PHASH", it, t) }, p3?.let { one("SAPISID3PHASH", it, t) }).joinToString(" ")
        }
    }

    private val CHANNEL_ID = Regex("UC[A-Za-z0-9_-]{22}")

    /**
     * Channels in a browse response (desktop or mobile web). Known renderers first; if YouTube
     * moved to a newer layout, any item that links to a channel (browseId UC…) inside the page
     * contents is taken with the nearest title above it.
     */
    fun extractChannels(root: JSONObject): List<ChannelItem> {
        val out = LinkedHashMap<String, ChannelItem>()
        for (key in listOf("channelRenderer", "gridChannelRenderer", "compactChannelRenderer", "channelListItemRenderer")) {
            for (c in findAll(root, key)) {
                val id = c.str("channelId") ?: c.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.str("browseId") ?: continue
                if (!CHANNEL_ID.matches(id)) continue
                val name = c.optJSONObject("title").text() ?: c.optJSONObject("displayName").text() ?: continue
                var av = bestThumb(c.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                if (av != null && av.startsWith("//")) av = "https:$av"
                out[id] = ChannelItem(id, name, av)
            }
        }
        if (out.isNotEmpty()) return out.values.toList()
        val scopes = listOf("contents", "onResponseReceivedActions", "onResponseReceivedCommands", "continuationContents", "onResponseReceivedEndpoints")
            .mapNotNull { root.opt(it) }
        val stack = ArrayList<JSONObject>()
        fun titleNear(): String? {
            for (i in stack.indices.reversed().take(10)) {
                val o = stack[i]
                for (k in listOf("title", "channelName", "displayName", "text")) {
                    val v = o.opt(k)
                    val t = when (v) { is JSONObject -> v.text(); is String -> v; else -> null }
                    if (!t.isNullOrBlank() && t.length < 120) return t
                }
            }
            return null
        }
        fun walk(n: Any?) {
            when (n) {
                is JSONObject -> {
                    stack.add(n)
                    val be = n.optJSONObject("browseEndpoint")
                    val id = be?.str("browseId")
                    if (id != null && CHANNEL_ID.matches(id) && id !in out) titleNear()?.let { out[id] = ChannelItem(id, it, null) }
                    val it = n.keys(); while (it.hasNext()) walk(n.opt(it.next()))
                    stack.removeAt(stack.lastIndex)
                }
                is JSONArray -> for (i in 0 until n.length()) walk(n.opt(i))
            }
        }
        scopes.forEach { walk(it) }
        return out.values.toList()
    }

    fun findContinuation(root: JSONObject): String? {
        findAll(root, "continuationCommand").lastOrNull()?.str("token")?.let { return it }
        return findAll(root, "nextContinuationData").lastOrNull()?.str("continuation")
    }
}

class StreamException(message: String) : Exception(message)

/** The YouTube session is missing or no longer accepted: the user has to sign in again. */
class NotSignedInException : java.io.IOException("Not signed in")

/** 1.0.11: extra channel header facts (YouTube-style channel page). */
data class ChannelHeader(val handle: String?, val videos: String?, val banner: String?)

/** 1.0.11: one playlist on a channel's Playlists tab. */
data class PlaylistItem(val id: String, val title: String, val thumbnail: String?, val videoCount: String?)
