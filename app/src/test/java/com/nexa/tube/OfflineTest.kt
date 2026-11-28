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

    @Test fun subscriptionImportTakeoutCsv() {
        val csv = "\uFEFFChannel Id,Channel Url,Channel Title\n" +
            "UCX6OQ3DkcsbYNE6H8uQQuVA,http://www.youtube.com/channel/UCX6OQ3DkcsbYNE6H8uQQuVA,MrBeast\n" +
            "UC_x5XG1OV2P6uZZ5FSM9Ttw,http://www.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw,\"Google, for Developers\"\n" +
            "UCX6OQ3DkcsbYNE6H8uQQuVA,http://www.youtube.com/channel/UCX6OQ3DkcsbYNE6H8uQQuVA,MrBeast\n"
        val l = com.nexa.tube.data.SubscriptionImport.parse(csv)
        assertEquals(2, l.size)
        assertEquals("UCX6OQ3DkcsbYNE6H8uQQuVA", l[0].id); assertEquals("MrBeast", l[0].name)
        assertEquals("Google, for Developers", l[1].name)
    }

    @Test fun subscriptionImportNewPipeAndOpml() {
        val json = """{"app_version":"0.27","subscriptions":[{"service_id":0,"url":"https://www.youtube.com/channel/UCX6OQ3DkcsbYNE6H8uQQuVA","name":"MrBeast"},{"service_id":1,"url":"https://soundcloud.com/x","name":"x"}]}"""
        val j = com.nexa.tube.data.SubscriptionImport.parse(json)
        assertEquals(1, j.size); assertEquals("MrBeast", j[0].name)
        val opml = """<opml><body><outline text="YouTube Subscriptions"><outline text="A &amp; B" title="A &amp; B" type="rss" xmlUrl="https://www.youtube.com/feeds/videos.xml?channel_id=UC_x5XG1OV2P6uZZ5FSM9Ttw"/></outline></body></opml>"""
        val o = com.nexa.tube.data.SubscriptionImport.parse(opml)
        assertEquals(1, o.size); assertEquals("A & B", o[0].name)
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
}
