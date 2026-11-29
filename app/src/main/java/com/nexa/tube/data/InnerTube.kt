package com.nexa.tube.data

import com.nexa.tube.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
 * No account, no cookies, no tracking: each request only carries a locale.
 */
object InnerTube {
    private const val WEB_VERSION = "2.20251120.01.00"
    private const val REMIX_VERSION = "1.20251117.01.00"
    private const val VR_VERSION = "1.62.27"
    const val VR_UA = "com.google.android.apps.youtube.vr.oculus/$VR_VERSION (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    private const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val SONGS_FILTER = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
    private const val CHANNEL_VIDEOS = "EgZ2aWRlb3PyBgQKAjoA"
    private const val CHANNEL_SHORTS = "EgZzaG9ydHPyBgUKA5oBAA%3D%3D"

    var hl = "en"
    var gl = "BD"

    val http: OkHttpClient = OkHttpClient.Builder()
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

    private suspend fun post(base: String, endpoint: String, body: JSONObject, ua: String, origin: String? = null, visitor: String? = null,
                             clientId: String? = null, clientVersion: String? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("$base/youtubei/v1/$endpoint?prettyPrint=false")
                .post(body.toString().toRequestBody(JSON_TYPE))
                .header("User-Agent", ua)
                .header("Content-Type", "application/json")
                .apply { if (origin != null) { header("Origin", origin); header("Referer", "$origin/") } }
                .apply { if (visitor != null) header("X-Goog-Visitor-Id", visitor) }
                .apply { if (clientId != null) { header("X-YouTube-Client-Name", clientId); header("X-YouTube-Client-Version", clientVersion ?: "") } }
                .build()
            http.newCall(req).execute().use { r ->
                val txt = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                JSONObject(txt)
            }
        }

    private suspend fun web(endpoint: String, extra: JSONObject.() -> Unit): JSONObject {
        val body = JSONObject().put("context", JSONObject().put("client", client("WEB", WEB_VERSION))).apply(extra)
        return post("https://www.youtube.com", endpoint, body, WEB_UA, "https://www.youtube.com")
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

    /** Anonymous visitor id (like a fresh browser cookie). YouTube bot-checks player requests without one. */
    @Volatile private var visitorData: String? = null
    @Volatile private var visitorAt = 0L

    private suspend fun visitor(fresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!fresh) visitorData?.let { if (now - visitorAt < 3 * 3600_000L) return it }
        return runCatching {
            web("visitor_id") {}.obj("responseContext")?.str("visitorData")
        }.getOrNull()?.also { visitorData = it; visitorAt = now }
    }

    private fun isBotCheck(reason: String?) = reason != null && (reason.contains("bot", true) || reason.contains("Sign in", true))

    /**
     * Resolves playable streams. [startClient] lets the player skip clients whose
     * URLs already failed mid-stream (it retries with the next client).
     */
    suspend fun player(videoId: String, startClient: Int = 0): StreamInfo {
        var firstError: String? = null
        var vd = visitor()
        for (pc in playerClients.drop(startClient.coerceIn(0, playerClients.size - 1))) {
            for (attempt in 0..1) {
                val ctx = pc.ctx().apply { if (vd != null) put("visitorData", vd) }
                val body = JSONObject()
                    .put("context", JSONObject().put("client", ctx))
                    .put("videoId", videoId)
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true)
                val j = try {
                    post("https://www.youtube.com", "player", body, pc.ua, visitor = vd, clientId = pc.id, clientVersion = pc.version)
                } catch (e: java.io.IOException) {
                    if (firstError == null) firstError = e.message; break
                }
                val status = j.obj("playabilityStatus")
                val st = status?.str("status")
                if (st != "OK") {
                    val reason = status?.str("reason") ?: st ?: "UNPLAYABLE"
                    // A bot check is tied to the visitor id: get a fresh one and ask again once.
                    if (attempt == 0 && isBotCheck(reason)) { vd = visitor(fresh = true); continue }
                    if (firstError == null) firstError = reason
                    if (st == "ERROR") throw StreamException(reason)
                    break
                }
                val sd = j.obj("streamingData")
                val hasDirect = (sd?.optJSONArray("adaptiveFormats").objects() + sd?.optJSONArray("formats").objects()).any { it.has("url") } ||
                    sd?.has("hlsManifestUrl") == true
                if (!hasDirect) { if (firstError == null) firstError = "No direct streams"; break }
                return parsePlayer(j, videoId, pc.ua)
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
    suspend fun search(query: String, continuation: String? = null): Page<VideoItem> {
        val j = web("search") { if (continuation != null) put("continuation", continuation) else put("query", query) }
        return Page(parseVideoList(j), findContinuation(j))
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("suggestqueries-clients6.youtube.com")
            .addPathSegments("complete/search").addQueryParameter("client", "youtube")
            .addQueryParameter("ds", "yt").addQueryParameter("hl", hl).addQueryParameter("q", query).build()
        runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", WEB_UA).build()).execute().use { r ->
                val t = r.body?.string().orEmpty()
                val start = t.indexOf('['); val end = t.lastIndexOf(']')
                if (start < 0 || end <= start) return@use emptyList()
                val arr = JSONArray(t.substring(start, end + 1)).optJSONArray(1) ?: return@use emptyList()
                (0 until arr.length()).mapNotNull { arr.optJSONArray(it)?.optString(0) }.filter { it.isNotBlank() }.take(8)
            }
        }.getOrDefault(emptyList())
    }

    // ------------------------------------------------------------ watch/next
    suspend fun next(videoId: String): WatchExtras {
        val j = web("next") { put("videoId", videoId) }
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

    // --------------------------------------------------------------- channel
    suspend fun channel(channelId: String, continuation: String? = null, shorts: Boolean = false): Pair<ChannelItem?, Page<VideoItem>> {
        val j = web("browse") {
            if (continuation != null) put("continuation", continuation)
            else { put("browseId", channelId); put("params", if (shorts) CHANNEL_SHORTS else CHANNEL_VIDEOS) }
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
        }
        val items = parseVideoList(j).map { if (it.channel.isEmpty() && info != null) it.copy(channel = info!!.name, channelId = channelId) else it }
        return info to Page(items, findContinuation(j))
    }

    // ----------------------------------------------------------------- music
    suspend fun musicSearch(query: String): List<VideoItem> {
        val j = remix("search") { put("query", query); put("params", java.net.URLDecoder.decode(SONGS_FILTER, "UTF-8")) }
        return findAll(j, "musicResponsiveListItemRenderer").mapNotNull { parseMusicRow(it) }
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
