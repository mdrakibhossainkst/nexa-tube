package com.nexa.tube

import com.nexa.tube.data.Community
import com.nexa.tube.data.InnerTube
import com.nexa.tube.player.StreamPicker
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Live end-to-end checks against YouTube / YouTube Music / SponsorBlock / RYD / lrclib.
 * Runs only when NEXATUBE_LIVE=1 (CI sets it), so offline builds are not blocked.
 */
class LiveApiTest {
    companion object {
        // "Me at the zoo" — the first YouTube video; stable, short, public.
        const val VID = "jNQXAC9IVRw"
        @JvmStatic @BeforeClass fun gate() { assumeTrue(System.getenv("NEXATUBE_LIVE") == "1") }
    }

    @Test fun playerGivesPlayableStreams() = runBlocking {
        val info = InnerTube.player(VID)
        assertEquals(VID, info.id)
        assertTrue("title", info.title.isNotBlank())
        assertTrue("formats", info.formats.isNotEmpty())
        val audio = info.formats.filter { it.audioOnly }
        assertTrue("audio formats", audio.isNotEmpty())
        val muxed = info.formats.firstOrNull { !it.audioOnly && !it.videoOnly }
        println("player: ${info.title} | ${info.formats.size} formats | audio ${audio.size} | muxed ${muxed?.itag} | captions ${info.captions.size}")
        // the chosen URL really serves bytes (range request, like ExoPlayer)
        val url = audio.first().url
        val req = Request.Builder().url(url).header("User-Agent", info.userAgent).header("Range", "bytes=0-1023").build()
        InnerTube.http.newCall(req).execute().use { r ->
            println("range GET -> ${r.code}")
            assertTrue("stream http ${r.code}", r.code == 206 || r.code == 200)
            assertTrue((r.body?.bytes()?.size ?: 0) > 0)
        }
        println("player client UA: ${info.userAgent.substringBefore('/')}")
    }

    /** Diagnostic only: datacenter IPs (CI) are often bot-checked; real phones are not. */
    @Test fun deepRangeDiagnostic() = runBlocking {
        for (vid in listOf("dQw4w9WgXcQ", "kJQP7kiw5Fk")) {
            val res = runCatching { InnerTube.player(vid) }
            if (res.isFailure) { println("deep $vid: player failed: ${res.exceptionOrNull()?.message}"); continue }
            val info = res.getOrThrow()
            val f = info.formats.firstOrNull { it.audioOnly && it.contentLength > 0 } ?: continue
            val mid = f.contentLength / 2
            val req = Request.Builder().url(f.url).header("User-Agent", info.userAgent).header("Range", "bytes=$mid-${mid + 65535}").build()
            val code = runCatching { InnerTube.http.newCall(req).execute().use { it.code } }.getOrDefault(-1)
            println("deep $vid via ${info.userAgent.substringBefore('/')}: mid-file range -> $code")
        }
    }

    @Test fun search() = runBlocking {
        val p = InnerTube.search("bangla natok")
        println("search: ${p.items.size} items, continuation=${p.continuation != null}; first=${p.items.firstOrNull()?.title}")
        assertTrue(p.items.size >= 5)
        assertTrue(p.items.all { it.id.length == 11 })
        if (p.continuation != null) {
            val p2 = InnerTube.search("bangla natok", p.continuation)
            println("search page 2: ${p2.items.size}")
            assertTrue(p2.items.isNotEmpty())
        }
    }

    @Test fun suggestions() = runBlocking {
        val s = InnerTube.suggestions("bangla")
        println("suggestions: $s")
        assertTrue(s.isNotEmpty())
    }

    @Test fun relatedVideos() = runBlocking {
        val n = InnerTube.next(VID)
        println("next: related ${n.related.size}, subs=${n.subscribersText}, published=${n.publishedText}")
        assertTrue(n.related.isNotEmpty())
    }

    @Test fun channel() = runBlocking {
        val info = InnerTube.player(VID)
        val (ch, page) = InnerTube.channel(info.channelId!!)
        println("channel: ${ch?.name} videos=${page.items.size}")
        assertTrue(page.items.isNotEmpty())
    }

    @Test fun music() = runBlocking {
        val songs = InnerTube.musicSearch("Arijit Singh")
        println("music search: ${songs.size}; first=${songs.firstOrNull()?.title} / ${songs.firstOrNull()?.channel}")
        assertTrue(songs.isNotEmpty())
        val home = InnerTube.musicHome()
        println("music home shelves: ${home.size} ${home.map { it.title }.take(5)}")
        assertTrue(home.isNotEmpty())
        val q = InnerTube.musicQueue(songs.first().id)
        println("radio queue: ${q.size}")
        assertTrue(q.isNotEmpty())
    }

    @Test fun communityApis() = runBlocking {
        val d = Community.dislikes(VID)
        println("RYD: $d")
        assertNotNull(d)
        val seg = Community.sponsorSegments("dQw4w9WgXcQ", Community.SB_CATEGORIES)
        println("SponsorBlock segments: ${seg.size}")
        val l = Community.lyrics("Coldplay", "Yellow", 266)
        println("lyrics synced lines: ${l?.synced?.size}")
        assertNotNull(l)
    }

    @Test fun streamPickerPrefersAvc() = runBlocking {
        val info = InnerTube.player(VID)
        val v = StreamPicker.bestVideo(info, 720)
        println("bestVideo: ${v?.itag} ${v?.mime} ${v?.height}p")
        if (v != null) assertTrue(!v.isAv1)
    }
}
