package com.nexa.tube.update

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nexa.tube.util.num
import com.nexa.tube.util.tr

/** Release notes shipped inside the app, so "What's New" works offline. Add every new version here. */
object ReleaseNotes {
    val bundled: Map<String, List<String>> = mapOf(
        "1.0.6" to listOf(
            "Comments under videos: tap \"Comments\" below a video to read the top comments (more load as you scroll) and open the replies. Signed in with Google, you can write a comment or reply — it appears at the top straight away.",
            "Update check fixed: it no longer says \"check the internet\" when the internet is fine, shows the real reason if the update server is busy, and the update pop-up now reliably appears every time you open the app until you update.",
            "Google sign-in is now in one place: Library › YouTube account (sign in, import subscriptions, sign out). Settings › YouTube account keeps only the on/off switch.",
            "New Settings › Storage: see how much space the app's cache uses and clear it with one tap (your downloads, library, history and settings stay).",
            "\"Quality on mobile data\" is now one simple choice, including \"Same as Wi-Fi\". The colour theme is shown once (just the colour circles).",
            "Removed dislike counts and alternative (DeArrow) titles. The app is lighter: smaller pictures and one font file less.",
        ),
        "1.0.5" to listOf(
            "Endless feed like YouTube: Home, topic chips, Subscriptions, Shorts and Search results keep loading more videos as you scroll — they never stop.",
            "Your YouTube account: signed in with Google, Home shows your account's personalised recommendations and History has a new \"YouTube history\" tab with your YouTube watch history. Turn it on or off any time in Settings › YouTube account.",
            "Fixed: the picture sometimes turned black while the sound went on. NexaTube now notices when no new picture arrives and brings it back by itself, at the same spot.",
            "Fixed: after the mini player, picture-in-picture or returning to the app, the video could stay black.",
        ),
        "1.0.4" to listOf(
            "Fixed: the app sometimes showed \"Couldn't load\" / no internet when opening, although the internet was on. It now retries by itself and loads as soon as the network is ready.",
            "While a video or a Short plays, the screen no longer turns off by itself. With audio only or Music, your phone's normal screen timeout applies.",
            "Computer version (Windows, Mac, Linux): new YouTube-website layout, videos start on the first click, all player controls on mouse-over, real 1080p, the screen stays on while a video plays, update pop-up, new Mac DMG and Windows installer design.",
        ),
        "1.0.3" to listOf(
            "New bottom bar order: Home, Shorts, Music, Subs, Library.",
            "No more vibration when a video, the next video, a Short or a song starts — playback notifications are now completely silent.",
            "Notifications now show the NexaTube logo in colour with a red accent inside the notification panel (Android always shows the small status-bar icon in one colour).",
            "When a new version is out, the update pop-up appears every time you open the app until you update.",
            "NexaTube is now also available for Windows, Mac (Apple Silicon and Intel) and Linux — download from the website.",
        ),
        "1.0.2" to listOf(
            "New Shorts tab in the bottom bar with a full-screen vertical-swipe Shorts player. The extra round Search button is gone — Search is in the top bar.",
            "New mini player like the original YouTube app: swipe the video down and it keeps playing in a small window in the corner, with close, play/pause and a thin red progress line.",
            "Import from YouTube is now just Gmail / Google sign-in: sign in once and your subscribed channels come in. You stay signed in, new subscriptions sync by themselves, and you can sign out any time.",
            "Download started and download finished pop up at the top of the screen for a moment, then stay in the notification bar with the NexaTube logo.",
            "Bengali text now uses Noto Sans Bengali, the standard Bengali font.",
            "Taps on the top bar no longer open the video behind it.",
        ),
        "1.0.1" to listOf(
            "New Liquid Glass design in dark and light: frosted top bar, floating glass tab bar and mini player (real blur on Android 12 and newer).",
            "Background and lock-screen playback with a media notification: picture, title, play/pause, next and previous.",
            "Smoother streaming: videos load in small pieces, a bigger buffer and Auto quality that follows your connection.",
            "Audio track picker for dubbed videos — videos always start in their original language.",
            "Import from YouTube works again: sign in with Google, or use your Google Takeout file (.zip or .csv).",
            "Import from YouTube and update check are now in Library too.",
            "Download notifications show the NexaTube icon in the status bar, and the app tells you when a download starts.",
            "Home is lighter and faster: the channel circles row is gone and Shorts moved to the topic chips.",
            "Second video in a row starts reliably.",
            "Open-source licences (including the MP3 encoder's LGPL notice) in About.",
        ),
        "1.0.0" to listOf(
            "New Ember Glass design: big rounded video cards, floating glass bottom bar and mini player, and your subscribed channels in a row at the top of Home.",
            "Download any video as a real MP3 (or M4A in original quality).",
            "Videos and music play to the end again (new YouTube connection that needs no account).",
            "Starts in 1080p on Wi-Fi and 720p on mobile data — change the quality any time from the player.",
            "Swipe the video down to shrink it into the mini player; swipe up for fullscreen.",
            "Thin YouTube-style seek bar.",
            "Same clean font on every phone, in English and Bengali.",
            "Import your YouTube subscriptions (Google Takeout file).",
            "Cast to your TV (smart TVs and boxes on the same Wi-Fi).",
            "Automatic updates: Settings shows your version and an Update button, and a new version announces itself inside the app.",
        ),
    )

    /** Bengali notes (shown when the app is in Bengali); versions without them fall back to English. */
    val bundledBn: Map<String, List<String>> = mapOf(
        "1.0.6" to listOf(
            "ভিডিওর নিচে কমেন্ট: ভিডিওর নিচে \"কমেন্ট\"-এ চাপ দিলে সেরা কমেন্টগুলো দেখবেন (স্ক্রল করলে আরও আসে), উত্তরগুলোও খুলতে পারবেন। Google দিয়ে সাইন ইন করা থাকলে নিজেও কমেন্ট বা উত্তর লিখতে পারবেন — সঙ্গে সঙ্গে সবার ওপরে দেখা যাবে।",
            "আপডেট চেক ঠিক করা হয়েছে: ইন্টারনেট ঠিক থাকলে আর \"ইন্টারনেট চেক করুন\" বলবে না, আপডেট সার্ভার ব্যস্ত থাকলে আসল কারণ দেখাবে, আর আপডেট না করা পর্যন্ত প্রতিবার অ্যাপ খুললেই আপডেট পপ-আপ নিশ্চিতভাবে আসবে।",
            "Google সাইন-ইন এখন এক জায়গায়: লাইব্রেরি › YouTube অ্যাকাউন্ট (সাইন ইন, সাবস্ক্রিপশন ইমপোর্ট, সাইন আউট)। সেটিংস › YouTube অ্যাকাউন্টে শুধু চালু/বন্ধের সুইচ থাকল।",
            "নতুন সেটিংস › স্টোরেজ: অ্যাপের ক্যাশ কত জায়গা নিচ্ছে দেখুন, এক চাপে মুছে ফেলুন (ডাউনলোড, লাইব্রেরি, ইতিহাস আর সেটিংস থেকে যাবে)।",
            "\"মোবাইল ডেটায় কোয়ালিটি\" এখন একটাই সহজ পছন্দ, \"ওয়াই-ফাইয়ের মতোই\" সহ। রঙের থিম এখন একবারই দেখায় (শুধু রঙের বৃত্তগুলো)।",
            "ডিসলাইকের সংখ্যা আর বিকল্প (DeArrow) শিরোনাম সরিয়ে দেওয়া হয়েছে। অ্যাপ আরও হালকা: ছবিগুলো ছোট, আর একটি ফন্ট ফাইল কম।",
        ),
        "1.0.5" to listOf(
            "YouTube-এর মতো অসীম ফিড: হোম, টপিক চিপ, সাবস্ক্রিপশন, শর্টস আর সার্চের ফলাফল — নিচে স্ক্রল করলেই আরও ভিডিও আসতে থাকে, কখনো শেষ হয় না।",
            "আপনার YouTube অ্যাকাউন্ট: Google দিয়ে সাইন ইন করা থাকলে হোমে আপনার অ্যাকাউন্টের নিজস্ব সুপারিশ দেখাবে, আর ইতিহাসে নতুন \"YouTube ইতিহাস\" ট্যাবে YouTube-এর দেখার ইতিহাস পাবেন। সেটিংস › YouTube অ্যাকাউন্ট থেকে যেকোনো সময় চালু বা বন্ধ করতে পারবেন।",
            "ঠিক করা হয়েছে: কখনো কখনো শব্দ চলতে থাকলেও ছবি কালো হয়ে যেত। এখন নতুন ছবি না এলে NexaTube নিজেই বুঝে একই জায়গা থেকে ছবি ফিরিয়ে আনে।",
            "ঠিক করা হয়েছে: মিনি প্লেয়ার, পিকচার-ইন-পিকচার বা অ্যাপে ফিরে আসার পর ভিডিও কালো হয়ে থাকতে পারত।",
        ),
    )

    fun forVersion(v: String): List<String> {
        val key = v.removePrefix("v")
        if (com.nexa.tube.util.isBangla()) bundledBn[key]?.let { return it }
        return bundled[key].orEmpty()
    }

    /** GitHub release text → lines (strips "- " / "* " bullets and headings). */
    fun fromMarkdown(md: String): List<String> = md.lines().map { it.trim().removePrefix("- ").removePrefix("* ").removePrefix("#").trim() }.filter { it.isNotEmpty() }
}

@Composable
private fun NotesList(lines: List<String>) {
    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        lines.forEach { l ->
            Row {
                Text("•  ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                Text(l, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** Popup inside the app when a new release has been published. */
@Composable
fun UpdatePopup() {
    val rel by Updater.popup.collectAsState()
    val r = rel ?: return
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { Updater.dismissPopup() },
        icon = { Icon(Icons.Rounded.SystemUpdate, null) },
        title = { Text(tr("নতুন আপডেট এসেছে", "Update available")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("NexaTube ${num(r.version)} এসেছে। আপনার কাছে আছে ${num(Updater.currentVersion)}।", "NexaTube ${r.version} is out. You have ${Updater.currentVersion}."),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val lines = ReleaseNotes.fromMarkdown(r.notes).ifEmpty { ReleaseNotes.forVersion(r.version) }
                if (lines.isNotEmpty()) { Text(tr("নতুন যা আছে", "What's new"), style = MaterialTheme.typography.titleSmall); NotesList(lines) }
            }
        },
        confirmButton = { Button(onClick = { Updater.downloadAndInstall(ctx, r) }) { Text(tr("আপডেট করুন", "Update")) } },
        dismissButton = { TextButton(onClick = { Updater.dismissPopup() }) { Text(tr("পরে", "Later")) } },
    )
}

/** Shown once, on the first open after an update. */
@Composable
fun WhatsNewDialog() {
    val ctx = LocalContext.current
    var version by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { version = Updater.whatsNewToShow(ctx) }
    val v = version ?: return
    val lines = ReleaseNotes.forVersion(v)
    if (lines.isEmpty()) return
    AlertDialog(
        onDismissRequest = { version = null },
        title = { Text(tr("নতুন যা আছে — ${num(v)}", "What's New in $v")) },
        text = { NotesList(lines) },
        confirmButton = { Button(onClick = { version = null }) { Text(tr("ঠিক আছে", "Got it")) } },
    )
}

/** Settings → "App updates" card: current version, latest status, Check + Update buttons. */
@Composable
fun UpdateSettingsCard() {
    val ctx = LocalContext.current
    val st by Updater.state.collectAsState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdate, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("বর্তমান ভার্সন ${num(Updater.currentVersion)}", "Current version ${Updater.currentVersion}"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                val sub = when (val s = st) {
                    UpdateState.Idle -> tr("আপডেট দেখতে 'চেক করুন' চাপুন", "Tap Check to look for updates")
                    UpdateState.Checking -> tr("খোঁজা হচ্ছে…", "Checking…")
                    is UpdateState.UpToDate -> tr("আপনি সর্বশেষ ভার্সনে আছেন", "You're on the latest version")
                    is UpdateState.Available -> tr("নতুন ভার্সন ${num(s.release.version)} এসেছে", "New version ${s.release.version} available")
                    is UpdateState.Downloading -> tr("ডাউনলোড হচ্ছে… ${num((s.progress * 100).toInt())}%", "Downloading… ${(s.progress * 100).toInt()}%")
                    is UpdateState.ReadyToInstall -> tr("ইনস্টলের জন্য তৈরি", "Ready to install")
                    is UpdateState.Failed -> s.message
                }
                Text(sub, style = MaterialTheme.typography.bodySmall, color = if (st is UpdateState.Available) MaterialTheme.colorScheme.primary else if (st is UpdateState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        (st as? UpdateState.Downloading)?.let { LinearProgressIndicator(progress = { it.progress }, modifier = Modifier.fillMaxWidth()) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            OutlinedButton(onClick = { Updater.check() }, enabled = st !is UpdateState.Checking && st !is UpdateState.Downloading) { Text(tr("চেক করুন", "Check")) }
            when (val s = st) {
                is UpdateState.Available -> Button(onClick = { Updater.downloadAndInstall(ctx, s.release) }) { Text(tr("আপডেট করুন", "Update")) }
                is UpdateState.ReadyToInstall -> Button(onClick = { Updater.install(ctx, s.file) }) { Text(tr("ইনস্টল করুন", "Install")) }
                else -> {}
            }
        }
    }
}
