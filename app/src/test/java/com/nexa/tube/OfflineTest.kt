package com.nexa.tube

import com.nexa.tube.data.Community
import com.nexa.tube.data.parseChapters
import com.nexa.tube.ui.screens.groupNumber
import com.nexa.tube.util.formatDuration
import com.nexa.tube.util.parseDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline checks of the pure helpers (no network). */
class OfflineTest {
    @Test fun durations() {
        assertEquals(0, parseDuration(null))
        assertEquals(65, parseDuration("1:05"))
        assertEquals(3723, parseDuration("1:02:03"))
        assertEquals("1:05", formatDuration(65))
        assertEquals("1:02:03", formatDuration(3723))
    }

    @Test fun donateNumberGrouping() {
        assertEquals("01920-363264", groupNumber("01920363264"))
        assertEquals("0161-9268-5013", groupNumber("016192685013"))
    }

    @Test fun chapters() {
        val c = parseChapters("Intro\n0:00 Start\n1:30 Middle part\n10:05 End\n")
        assertEquals(3, c.size)
        assertEquals(0, c[0].startSec); assertEquals(90, c[1].startSec); assertEquals(605, c[2].startSec)
        assertEquals("Middle part", c[1].title)
        assertTrue(parseChapters("no chapters here 1:00 only one").isEmpty())
    }

    @Test fun lrc() {
        val l = Community.parseLrc("[00:01.50] first\n[00:10.00]second\n[01:00.25] third")
        assertEquals(3, l.size)
        assertEquals(1500L, l[0].timeMs)
        assertEquals("second", l[1].text.trim())
        assertEquals(60250L, l[2].timeMs)
    }

    @Test fun signedInChannelsParse() {
        val desktop = org.json.JSONObject("""{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"shelfRenderer":{"content":{"expandedShelfContentsRenderer":{"items":[
            {"channelRenderer":{"channelId":"UCX6OQ3DkcsbYNE6H8uQQuVA","title":{"simpleText":"MrBeast"},"thumbnail":{"thumbnails":[{"url":"//yt3.ggpht.com/a","width":88}]}}},
            {"channelRenderer":{"channelId":"UC_x5XG1OV2P6uZZ5FSM9Ttw","title":{"runs":[{"text":"Google for Developers"}]}}}]}}}}]}},
            {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"TOKEN2"}}}}]}}}}]}}}""")
        val l = com.nexa.tube.data.InnerTube.extractChannels(desktop)
        assertEquals(2, l.size); assertEquals("MrBeast", l[0].name); assertEquals("https://yt3.ggpht.com/a", l[0].avatar)
        assertEquals("TOKEN2", com.nexa.tube.data.InnerTube.findContinuation(desktop))
        // newer layout without channelRenderer: any channel link with its nearest title
        val vm = org.json.JSONObject("""{"header":{"x":{"browseEndpoint":{"browseId":"UCAAAAAAAAAAAAAAAAAAAAAA"},"title":"Own"}},"contents":{"list":[{"listItemViewModel":{"title":{"content":"Kurzgesagt"},
            "rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"UCsXVk37bltHxD1rDPwtNM8Q"}}}}}}}]}}""")
        val v = com.nexa.tube.data.InnerTube.extractChannels(vm)
        assertEquals(1, v.size); assertEquals("UCsXVk37bltHxD1rDPwtNM8Q", v[0].id); assertEquals("Kurzgesagt", v[0].name)
    }

    @Test fun signedInAuthorization() {
        val a = com.nexa.tube.data.InnerTube.sidAuthorization(mapOf("SAPISID" to "abc", "__Secure-1PAPISID" to "p1", "__Secure-3PAPISID" to "p3"), "https://www.youtube.com")!!()
        assertTrue(Regex("SAPISIDHASH \\d+_[0-9a-f]{40} SAPISID1PHASH \\d+_[0-9a-f]{40} SAPISID3PHASH \\d+_[0-9a-f]{40}").matches(a))
        assertTrue(com.nexa.tube.data.InnerTube.sidAuthorization(mapOf("SID" to "x"), "https://www.youtube.com") == null)
        val out = org.json.JSONObject("""{"responseContext":{"serviceTrackingParams":[{"service":"GFEEDBACK","params":[{"key":"logged_in","value":"0"}]}]}}""")
        assertTrue(com.nexa.tube.data.InnerTube.isLoggedOut(out))
        assertTrue(!com.nexa.tube.data.InnerTube.isLoggedOut(org.json.JSONObject("""{"responseContext":{"serviceTrackingParams":[{"params":[{"key":"logged_in","value":"1"}]}]}}""")))
    }

    @Test fun updaterVersionCompare() {
        val u = com.nexa.tube.update.Updater
        assertTrue(u.isNewer("1.0.1", "1.0.0")); assertTrue(u.isNewer("v1.0.10", "1.0.9")); assertTrue(u.isNewer("1.1", "1.0.9"))
        assertTrue(!u.isNewer("1.0.0", "1.0.0")); assertTrue(!u.isNewer("1.0.0", "1.0.1"))
        val r = u.parseRelease("""{"tag_name":"v1.0.1","draft":false,"prerelease":false,"body":"- Fix","html_url":"https://x","assets":[{"name":"NexaTube-1.0.1.apk","browser_download_url":"https://x/a.apk","size":10}]}""")!!
        assertEquals("1.0.1", r.version); assertEquals("https://x/a.apk", r.apkUrl)
        assertTrue(u.parseRelease("""{"tag_name":"v2","draft":true}""") == null)
        assertEquals(listOf("Fix"), com.nexa.tube.update.ReleaseNotes.fromMarkdown(r.notes))
    }

    @Test fun mp3EncoderMakesRealMp3() {
        val rate = 44100; val secs = 3
        val enc = com.nexa.tube.download.Mp3Encoder(rate, 2, 192)
        val out = java.io.ByteArrayOutputStream()
        out.write(com.nexa.tube.download.Mp3Encoder.id3("Test song", "Nexa"))
        val chunk = ShortArray(4096 * 2)
        var t = 0
        repeat(rate * secs / 4096) {
            for (i in 0 until 4096) {
                val v = (Math.sin(2 * Math.PI * 440 * t / rate) * 12000).toInt().toShort(); t++
                chunk[i * 2] = v; chunk[i * 2 + 1] = v
            }
            enc.encode(chunk, chunk.size, out)
        }
        enc.finish(out)
        val b = out.toByteArray()
        assertEquals("ID3", String(b, 0, 3, Charsets.ISO_8859_1))
        val tagLen = 10 + ((b[6].toInt() shl 21) or (b[7].toInt() shl 14) or (b[8].toInt() shl 7) or b[9].toInt())
        // first MPEG-1 Layer III frame header right after the tag: 0xFF 0xFB
        assertEquals(0xFF, b[tagLen].toInt() and 0xFF)
        assertEquals(0xFB, b[tagLen + 1].toInt() and 0xFF)
        val audioBytes = b.size - tagLen
        println("mp3 test: $audioBytes bytes for $secs s at 192 kbps")
        assertTrue("size $audioBytes", audioBytes in 60_000..90_000)
    }
}
