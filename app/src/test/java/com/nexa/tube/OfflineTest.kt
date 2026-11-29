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

    // ---------------------------------------------------------------- 1.0.6
    @Test fun updaterThreeSources() {
        val u = com.nexa.tube.update.Updater
        val F = com.nexa.tube.update.Updater.Found.Rel::class.java
        // (a) site, current shape without apk_url / notes / page, size null
        val a = u.parseSite("""{"released":true,"version":"1.0.5","date":"","name":"NexaTube-1.0.5.apk","size":null,"files":{}}""")
        assertTrue(F.isInstance(a))
        val ra = (a as com.nexa.tube.update.Updater.Found.Rel).release
        assertEquals("1.0.5", ra.version)
        assertEquals("https://github.com/mdrakibhossainkst/nexa-tube/releases/download/v1.0.5/NexaTube-1.0.5.apk", ra.apkUrl)
        assertEquals("https://github.com/mdrakibhossainkst/nexa-tube/releases/tag/v1.0.5", ra.pageUrl)
        assertEquals(0L, ra.apkSize)
        // (a) full shape
        val b = (u.parseSite("""{"released":true,"version":"v1.0.6","name":"NexaTube-1.0.6.apk","size":6000000,"apk_url":"https://example.org/x.apk","notes":"- New\n- Fix","page":"https://example.org/p"}""") as com.nexa.tube.update.Updater.Found.Rel).release
        assertEquals("1.0.6", b.version); assertEquals("https://example.org/x.apk", b.apkUrl); assertEquals(6000000L, b.apkSize)
        assertEquals("https://example.org/p", b.pageUrl)
        assertEquals(listOf("New", "Fix"), com.nexa.tube.update.ReleaseNotes.fromMarkdown(b.notes))
        assertTrue(u.parseSite("""{"released":false}""") === com.nexa.tube.update.Updater.Found.NoRelease)
        assertTrue(runCatching { u.parseSite("""{"released":true,"version":"garbage"}""") }.isFailure)
        // (b) github redirect
        val c = (u.parseGithubLocation("https://github.com/mdrakibhossainkst/nexa-tube/releases/tag/v1.0.5") as com.nexa.tube.update.Updater.Found.Rel).release
        assertEquals("1.0.5", c.version)
        assertEquals("https://github.com/mdrakibhossainkst/nexa-tube/releases/download/v1.0.5/NexaTube-1.0.5.apk", c.apkUrl)
        assertEquals("", c.notes)
        assertTrue(u.parseGithubLocation("https://github.com/mdrakibhossainkst/nexa-tube/releases") === com.nexa.tube.update.Updater.Found.NoRelease)
        assertTrue(runCatching { u.parseGithubLocation("https://github.com/login") }.isFailure)
        assertTrue(runCatching { u.parseGithubLocation(null) }.isFailure)
        // comparison against the running version
        assertTrue(u.isNewer(c.version, "1.0.4")); assertTrue(!u.isNewer(c.version, "1.0.6")); assertTrue(u.isNewer("1.0.10", "1.0.6"))
    }

    @Test fun commentsWatchEntry() {
        val P = com.nexa.tube.data.CommentParser
        val on = org.json.JSONObject("""{"contents":{"twoColumnWatchNextResults":{"results":{"results":{"contents":[
          {"itemSectionRenderer":{"sectionIdentifier":"comments-entry-point","contents":[{"commentsEntryPointHeaderRenderer":{"commentCount":{"simpleText":"1.2K"},
            "contentRenderer":{"commentsEntryPointTeaserRenderer":{"teaserAvatar":{"thumbnails":[{"url":"https://a/1.jpg","width":48}]},"teaserContent":{"simpleText":"Great video"}}}}}]}},
          {"itemSectionRenderer":{"sectionIdentifier":"comment-item-section","contents":[{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"TOK1"}}}}]}}]}}}},
          "engagementPanels":[{"engagementPanelSectionListRenderer":{"panelIdentifier":"engagement-panel-comments-section","header":{"engagementPanelTitleHeaderRenderer":{"contextualInfo":{"runs":[{"text":"1,234"}]}}}}}]}""")
        val e = P.watchEntry(on)
        assertEquals("TOK1", e.token); assertEquals("1,234", e.countText); assertEquals("Great video", e.teaserText); assertEquals(null, e.disabledText)
        val off = org.json.JSONObject("""{"contents":{"x":[{"itemSectionRenderer":{"sectionIdentifier":"comment-item-section","contents":[{"messageRenderer":{"text":{"runs":[{"text":"Comments are turned off. "},{"text":"Learn more"}]}}}]}}]}}""")
        val d = P.watchEntry(off)
        assertEquals(null, d.token); assertTrue(d.disabledText!!.startsWith("Comments are turned off"))
    }

    @Test fun commentsPageBothFormats() {
        val P = com.nexa.tube.data.CommentParser
        // new entity format
        val nu = org.json.JSONObject("""{"onResponseReceivedEndpoints":[
          {"reloadContinuationItemsCommand":{"continuationItems":[{"commentsHeaderRenderer":{"countText":{"runs":[{"text":"57"},{"text":" Comments"}]},
             "createRenderer":{"commentSimpleboxRenderer":{"submitButton":{"buttonRenderer":{"serviceEndpoint":{"createCommentEndpoint":{"createCommentParams":"CP1"}}}}}}}}]}},
          {"reloadContinuationItemsCommand":{"continuationItems":[
            {"commentThreadRenderer":{"commentViewModel":{"commentViewModel":{"commentKey":"k1","toolbarStateKey":"t1","commentSurfaceKey":"s1","commentId":"C1","pinnedText":"Pinned by X"}},
              "replies":{"commentRepliesRenderer":{"contents":[{"continuationItemRenderer":{"button":{"buttonRenderer":{"command":{"continuationCommand":{"token":"RTOK"}}}}}}],"viewReplies":{"buttonRenderer":{"text":{"runs":[{"text":"3 replies"}]}}}}}}},
            {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"NEXT2"}}}}]}}],
          "frameworkUpdates":{"entityBatchUpdate":{"mutations":[
            {"entityKey":"k1","payload":{"commentEntityPayload":{"key":"k1","properties":{"commentId":"C1","content":{"content":"Hello world"},"publishedTime":"2 days ago"},
               "author":{"displayName":"@alice","avatarThumbnailUrl":"https://a/alice.jpg","channelId":"UCalice","isCreator":true},
               "toolbar":{"likeCountNotliked":"12","replyCount":"3"}}}},
            {"entityKey":"s1","payload":{"commentSurfaceEntityPayload":{"key":"s1","replyCommand":{"innertubeCommand":{"createCommentReplyDialogEndpoint":{"dialog":{"commentReplyDialogRenderer":{"replyButton":{"buttonRenderer":{"serviceEndpoint":{"createCommentReplyEndpoint":{"createReplyParams":"RP1"}}}}}}}}}}}}]}}}""")
        val p = P.page(nu)
        assertEquals(1, p.comments.size)
        val c = p.comments[0]
        assertEquals("C1", c.id); assertEquals("@alice", c.author); assertEquals("Hello world", c.text); assertEquals("12", c.likes)
        assertEquals(3, c.replyCount); assertEquals("RTOK", c.repliesToken); assertEquals("RP1", c.replyParams)
        assertTrue(c.pinned); assertTrue(c.byOwner); assertEquals("2 days ago", c.published)
        assertEquals("NEXT2", p.next); assertEquals("CP1", p.createParams); assertEquals("57 Comments", p.countText)
        // old renderer format (append)
        val old = org.json.JSONObject("""{"onResponseReceivedEndpoints":[{"appendContinuationItemsAction":{"continuationItems":[
          {"commentThreadRenderer":{"comment":{"commentRenderer":{"commentId":"O1","authorText":{"simpleText":"@bob"},"contentText":{"runs":[{"text":"Old "},{"text":"style"}]},
             "publishedTimeText":{"runs":[{"text":"1 year ago"}]},"voteCount":{"simpleText":"5"},"replyCount":2,"authorIsChannelOwner":false,
             "actionButtons":{"commentActionButtonsRenderer":{"replyButton":{"buttonRenderer":{"navigationEndpoint":{"createCommentReplyDialogEndpoint":{"dialog":{"commentReplyDialogRenderer":{"replyButton":{"buttonRenderer":{"serviceEndpoint":{"createCommentReplyEndpoint":{"createReplyParams":"ORP"}}}}}}}}}}}}}}}},
          {"commentRenderer":{"commentId":"O2","authorText":{"simpleText":"@carol"},"contentText":{"simpleText":"a reply"}}}]}}]}""")
        val q = P.page(old)
        assertEquals(listOf("O1", "O2"), q.comments.map { it.id })
        assertEquals("Old style", q.comments[0].text); assertEquals(2, q.comments[0].replyCount); assertEquals("ORP", q.comments[0].replyParams)
        assertEquals(null, q.next)
        // reply page in new format (commentViewModel items directly)
        val rep = org.json.JSONObject("""{"onResponseReceivedEndpoints":[{"appendContinuationItemsAction":{"continuationItems":[{"commentViewModel":{"commentKey":"k9","commentId":"R9"}}]}}],
          "frameworkUpdates":{"entityBatchUpdate":{"mutations":[{"entityKey":"k9","payload":{"commentEntityPayload":{"key":"k9","properties":{"commentId":"R9","content":{"content":"reply!"}},"author":{"displayName":"@dan"},"toolbar":{}}}}]}}}""")
        assertEquals("reply!", P.page(rep).comments.single().text)
        // posted comment
        val posted = org.json.JSONObject("""{"actions":[{"runAttestationCommand":{}},{"createCommentAction":{"contents":{"commentThreadRenderer":{"commentViewModel":{"commentViewModel":{"commentKey":"kp","commentId":"P1"}}}}}}],
          "frameworkUpdates":{"entityBatchUpdate":{"mutations":[{"entityKey":"kp","payload":{"commentEntityPayload":{"key":"kp","properties":{"commentId":"P1","content":{"content":"my comment"}},"author":{"displayName":"@me"},"toolbar":{}}}}]}},
          "actionResult":{"status":"STATUS_SUCCEEDED"}}""")
        P.checkPostResult(posted)
        val pc = P.posted(posted)!!
        assertEquals("P1", pc.id); assertEquals("my comment", pc.text); assertTrue(pc.local)
        assertTrue(runCatching { P.checkPostResult(org.json.JSONObject("""{"actionResult":{"status":"STATUS_FAILED","feedback":[{"message":"Comment failed to post."}]}}""")) }
            .exceptionOrNull()?.message == "Comment failed to post.")
        assertEquals(null, P.posted(org.json.JSONObject("{}")))
    }

    /**
     * C3: every launcher / splash / notification icon exists in each density at the right size and decodes.
     * javax.imageio is not on the Android unit-test compile classpath, so it is reached by reflection
     * (the test JVM has it at run time; TwelveMonkeys adds the WebP reader).
     */
    private class Img(val o: Any) {
        private fun call(n: String, vararg a: Any): Any = o.javaClass.getMethod(n, *a.map { if (it is Int) Int::class.javaPrimitiveType!! else it.javaClass }.toTypedArray()).invoke(o, *a)
        val width get() = call("getWidth") as Int
        val height get() = call("getHeight") as Int
        fun argb(x: Int, y: Int) = call("getRGB", x, y) as Int
        val hasAlpha get() = call("getColorModel").let { it.javaClass.getMethod("hasAlpha").invoke(it) as Boolean }
    }
    private fun readImage(f: java.io.File): Img? {
        val io = Class.forName("javax.imageio.ImageIO")
        io.getMethod("scanForPlugins").invoke(null)
        return io.getMethod("read", java.io.File::class.java).invoke(null, f)?.let { Img(it) }
    }

    @Test fun iconResources() {
        val res = java.io.File("src/main/res").let { if (it.isDirectory) it else java.io.File("app/src/main/res") }
        assertTrue("res dir not found from " + java.io.File(".").absolutePath, res.isDirectory)
        val dens = listOf("mdpi" to 1.0, "hdpi" to 1.5, "xhdpi" to 2.0, "xxhdpi" to 3.0, "xxxhdpi" to 4.0)
        fun check(dir: String, name: String, base: Int, ext: String) {
            for ((d, f) in dens) {
                val file = java.io.File(res, "$dir-$d/$name.$ext")
                assertTrue("missing $file", file.isFile)
                val img = readImage(file)
                assertTrue("can't decode $file", img != null)
                val want = Math.round(base * f).toInt()
                assertEquals("width of $file", want, img!!.width); assertEquals("height of $file", want, img.height)
            }
        }
        for (n in listOf("ic_launcher", "ic_launcher_round")) check("mipmap", n, 48, "webp")
        for (n in listOf("ic_launcher_foreground", "ic_launcher_monochrome")) check("mipmap", n, 108, "webp")
        check("drawable", "nexa_splash_icon", 288, "webp")
        check("drawable", "ic_stat_nexatube", 24, "png")
        for ((d, _) in dens) {
            val file = java.io.File(res, "drawable-$d/ic_stat_nexatube.png")
            val img = readImage(file)!!
            assertTrue("$file needs alpha", img.hasAlpha)
            val colours = HashSet<Int>(); var seen = 0; var clear = 0
            for (y in 0 until img.height) for (x in 0 until img.width) {
                val px = img.argb(x, y); val a = px ushr 24
                if (a == 0) clear++ else if (a > 200) { colours.add(px and 0xFFFFFF); seen++ }
            }
            assertTrue("$file is empty", seen > 0); assertTrue("$file has no transparent area", clear > 0)
            assertEquals("$file must be one colour", 1, colours.size)
        }
        // adaptive icon XML points at existing resources
        val xml = java.io.File(res, "mipmap-anydpi-v26/ic_launcher.xml").readText()
        for (m in Regex("""@mipmap/(\w+)""").findAll(xml)) assertTrue(m.value, java.io.File(res, "mipmap-xxxhdpi/${m.groupValues[1]}.webp").isFile)
        val large = java.io.File(res, "drawable-nodpi/nexa_notif_large.webp")
        assertTrue("notification large icon", large.isFile && readImage(large) != null)
    }
}
