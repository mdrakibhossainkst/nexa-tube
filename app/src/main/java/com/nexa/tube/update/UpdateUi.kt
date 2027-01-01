package com.nexa.tube.update

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.ui.res.painterResource
import com.nexa.tube.R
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
        "3.0.7" to listOf(
            "Your account name and picture now show in the profile everywhere — phone, computer and web — instead of just Google.",
            "Desktop design now truly matches the web version — same home, same side menu under the hamburger, same watch page and same search — with only the Back and Forward buttons kept in the software.",
            "Comments fixed: when you are signed in, comments load under the video instead of showing a sign-in expired message or an error.",
            "Picture-in-picture fixed: pausing in the small window really pauses — the seconds and progress bar stop — and the X button closes it for good instead of opening the big player again.",
            "Chapters show on the web and in the apps the same way: Bengali digits and chapter titles written before or after the time are recognised too.",
            "Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!",
        ),
        "3.0.6" to listOf(
            "Tapping the next video no longer closes the app: while one video loads, tapping another now safely replaces it and plays.",
            "Scrolling fixed everywhere: Search, Home, Library, comments and every list now swipe and drag smoothly, including with a mouse or air mouse. Shorts move to the next one with a drag too.",
            "Topic chips fixed: Tech, Cooking and the other chips on top now load videos instead of showing an empty page.",
            "Mini player handle: pull the small player's handle up to make it bigger — pull far enough and it opens full screen. The corner grip works the same way.",
            "Search like YouTube: All now shows mostly full/long videos with a Shorts shelf now and then, instead of a page full of Shorts — on phone, computer and web.",
            "Picture-in-picture on desktop: the PiP button now shrinks NexaTube into a small always-on-top window that keeps playing while you work, just like on the web.",
            "Desktop matches the web version with all changes, keeping only its Back and Forward buttons. The mobile design follows the web too.",
            "Share makes a NexaTube link everywhere: sharing from any device copies web-nexatube.pages.dev/watch?v=... — it plays on the web, or in the app when NexaTube is installed.",
            "Volume remembered: leave the volume where you like it and NexaTube keeps that level next time you open it or play anything — change it and the new level is remembered, mute included.",
            "Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!",
        ),
        "3.0.5" to listOf(
            "Picture-in-picture fixed everywhere: shrink a video, then tap another video and it opens big and plays; tap the small video itself and it grows back. No more two screens at once.",
            "Returning from picture-in-picture no longer shows the splash screen, and no video ever plays over the splash. Coming back from the background shows no splash either.",
            "Sign-in with mail and password, like before: Google's own sign-in page opens everywhere — phone, computer and web — and your account stays signed in after that.",
            "Desktop now matches the web version exactly — same home, same menu, same player — with Back and Forward buttons kept in the software.",
            "Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!",
        ),
        "3.0.4" to listOf(
            "Your phone's account, like YouTube: tap Sign in (or the profile picture at the top) and NexaTube shows the Google accounts already on your phone — pick one and continue with it, no e-mail to type. Google may ask for the password the first time; after that the account stays signed in by itself. Tap your profile picture any time to switch to another account, or add another account from your phone.",
            "Search filters: filter chips in Search, like YouTube — All, Today, This week, This month, Long videos, Shorts and Live. Tap a chip and the same search runs again with that filter, so you only see videos from today, only long videos over 20 minutes, only Shorts, or only live streams.",
            "Playlists you arrange yourself: create your own playlists, save videos to them from any video's menu, remove videos, and now arrange the order with the up / down buttons in the playlist. The order is saved on your device.",
            "Audio only on mobile data: Settings > Quality on mobile data now has an Audio only (saves data) choice — on mobile data videos play as sound only (no video is downloaded at all, so it saves the most data), and on Wi-Fi they show video as usual.",
            "Chapters: when a video has chapters, the current chapter's name now shows right under the player; tap it for the chapter list and tap any chapter to jump straight to that part. The chapter playing now is highlighted in the list.",
            "Continue watching: Home now has a Continue watching row with the videos you left unfinished and a red progress line showing how far you got. Tap one and it resumes exactly where you stopped; tap the small X to remove it from the row.",
            "Search results like YouTube: long videos show with big thumbnails and the channel name, and Shorts appear the way YouTube shows them — on phone and computer.",
            "Channel pages: Videos, Shorts and Playlists tabs now load reliably, even when YouTube refuses the first request.",
            "Comment replies: tap View replies under any comment to open its replies, with more loading as you go.",
            "News from NexaTube now shows only once: an admin notification appears one time and never repeats.",
            "NexaTube on the web has a new address: web-nexatube.pages.dev — open it in any browser, no install needed.",
            "Easier sign-in, no code to match: on the web, Google's page opens ready — pick your account and tap Allow. In the app your account continues by itself and switching takes one tap.",
            "Video links like YouTube: Share now copies a NexaTube link (web-nexatube.pages.dev/watch?v=...) — with the app installed it opens here, without it on the web. On the web, playing a video puts its link in the address bar.",
            "Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!",
        ),
        "3.0.3" to listOf(
            "YouTube links now open in NexaTube: tap a shared YouTube link and the video opens here. NexaTube asks once for your phone's permission and takes you straight to the right setting — you can also turn it on any time in Settings.",
            "Opening a video from a link now waits for the splash screen to finish, then the video appears.",
            "Links in video descriptions are now highlighted and tappable — YouTube links open inside NexaTube, other links open in your browser.",
            "Hashtags, mentions and timestamps in descriptions are highlighted and tappable too.",
            "Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!",
        ),
        "3.0.2" to listOf(
            "Home fixed for real: videos now load when you open NexaTube. YouTube was refusing NexaTube's requests because they carried no visitor cookies — NexaTube now visits YouTube like a browser first, and if a request is still refused it automatically tries another way, so the \"Couldn't load\" screen no longer appears.",
            "Home now loads while the splash screen is showing, so your videos are ready as soon as it ends.",
        ),
        "3.0.1" to listOf(
            "Home fixed properly: videos now load when you open NexaTube — the \"Couldn't load\" screen that appeared most of the time is gone. NexaTube now asks YouTube more gently and tries another way automatically if the first one is refused, and your last videos stay on screen while new ones load.",
            "NexaTube news fixed: a notification sent from NexaTube now arrives as soon as you open the app.",
        ),
        "3.0.0" to listOf(
            "New splash screen: NexaTube now opens with the new splash video on every device.",
            "Home fixed: videos now load reliably when you open NexaTube — the empty \"No video yet\" screen no longer stays.",
        ),
        "2.2.7" to listOf(
            "Splash screen fixed: NexaTube now opens straight into the animated splash on solid black — no big logo appears before it on phone, TV or computer.",
        ),
        "2.2.6" to listOf(
            "New animated splash screen: the NexaTube logo moves aside and the NexaTube name appears beside it on solid black.",
            "Search fixed: searching no longer fails with an error — NexaTube now tries another way automatically if YouTube refuses the first one.",
            "Search is much faster: results load quickly and repeat searches open instantly.",
            "Voice search now hears Bangla and English automatically — just tap the mic and speak, there is no language to pick.",
            "Long search text fixed: a long search now stays visible and can be scrolled in the search box, and tapping search opens the keyboard at once.",
            "NexaTube news: important news from NexaTube can now reach you as a notification with the NexaTube logo.",
            "Special thanks to the user who reported these TV and phone issues and helped us improve NexaTube.",
            "Mini player: the centre play/pause button now hides by itself while playing — tap the mini player to show it again.",
            "TV queue: the queue side panel now scrolls with an air-mouse pointer swipe, and the highlighted item shows at once with the remote.",
            "TV popup player: changing the video in the popup queue no longer leaves a black screen.",
            "Phone: the bottom menu bar now sits close to the bottom edge.",
            "TV: items below the comments bar scroll properly again — scrolling no longer closes the app.",
        ),
        "2.2.5" to listOf(
            "Special thanks to the user who reported these TV issues and helped us improve NexaTube.",
            "TV: NexaTube now starts in landscape on TV, matching the TV screen from the first moment.",
            "TV queue: the queue now opens as a side panel on the right of the TV screen, easy to scroll with the remote.",
            "TV scrolling: up/down scrolling now glides smoothly, like left/right scrolling.",
            "TV popup player: the queue button now opens the queue list inside the popup itself.",
        ),
        "2.2.4" to listOf(
            "Special thanks to the user who reported these TV player issues and helped us improve NexaTube.",
            "TV popup player: controls now hide by themselves while playing — tap the popup to show them again for a few seconds.",
            "TV popup player: a seek bar and a queue button are now on the popup itself.",
            "Big TV screens: the comments bar no longer covers Up next and Queue, and scrolling to them works properly.",
        ),
        "2.2.3" to listOf(
            "TV music popup: leaving the app while music or audio plays now keeps a floating player on the TV home screen with play, pause, stop, previous and next controls — no notification panel needed.",
        ),
        "2.2.2" to listOf(
            "TV popup player controls: play, pause, stop, previous and next buttons now show on the small floating window, with a corner handle to drag and resize it.",
        ),
        "2.2.1" to listOf(
            "TV small window fixed: on TVs without picture-in-picture, going Home now keeps the video in a smaller floating bubble (allow display over other apps in Settings).",
        ),
        "2.2.0" to listOf(
            "Smart TV remote fixed properly: Up/Down now walks the videos on the main page and the page scrolls with you — no more jumping between the top menu and the bottom bar.",
            "Picture-in-picture fixed: leave the app while a video plays and it keeps playing in a small floating window you can move and resize.",
            "Report a problem: when the problem you reported is fixed, NexaTube itself will notify you on this device — no contact details needed.",
        ),
        "2.1.9" to listOf(
            "Air mouse and TV remote navigation fixed on the main page: press the direction keys and a clear red ring shows where you are; OK opens the video.",
            "Works on TV boxes too — NexaTube now appears in the TV launcher.",
        ),
        "2.1.8" to listOf(
            "New splash screen with the Nexa Software Hub branding near the bottom.",
            "Dark and light now follow your phone automatically, for the splash screen and the whole app — or set Dark or Light yourself in Settings.",
        ),
        "2.1.7" to listOf(
            "New splash screen: the NexaTube logo with the Nexa Software Hub logo — A product of Nexa Software Hub.",
            "New developer photo in About.",
            "Update notifications: NexaTube now checks for a new version in the background, even when the app is closed, and tells you with a notification showing the NexaTube logo. Tap it and the update popup opens.",
            "Updating is clearer: tap Update and the download progress bar shows inside the app and in the notification shade; when it finishes, Android's install screen opens by itself.",
            "Every NexaTube notification now carries the NexaTube logo — the small icon in the status bar and the colour logo inside the notification.",
        ),
        "2.1.6" to listOf(
            "Videos start much faster: less waiting before the first frame, on every device.",
            "Smoother scrolling and playback: heavy glass-blur layers removed, images decoded at the right size.",
            "Bigger, clearer icons everywhere — the top bar, cards, search, player and settings.",
            "The bottom bar no longer covers videos while you scroll.",
            "Portrait fullscreen now shows the whole video with black bars, never zoomed or cropped.",
        ),
        "2.1.5" to listOf(
            "Report a problem: a new button in Library and the top bar — describe any problem, add a screenshot if you like, and it goes straight to the developer.",
        ),
        "2.1.1" to listOf(
            "Desktop fix: pages scroll properly again — Home loads more videos as you scroll, Settings and every other page scroll, and the page no longer slides sideways. Tab switches (Home, Shorts, Music) are faster and smoother, and the extra menu button beside the logo is gone — click the logo to expand or collapse the sidebar. The phone app is unchanged apart from this version number.",
        ),
        "2.1.0" to listOf(
            "New Design A Crystal Clear look in dark and light: clear neutral glass, a floating capsule tab bar with a separate round search button, and a frosted top bar. Red shows only where something is selected.",
            "The mini player is now a small floating popup with only the video — no title. Drag it anywhere, drag its bottom corner to make it smaller or bigger, tap it to open the full player. It never jumps to fullscreen while you drag.",
            "Voice search: tap the microphone in Search and speak — Bengali or English is detected automatically where your phone supports it, with Bangla / English choices if it does not.",
            "Comments can be translated into Bengali with one tap, and you can switch back to the original text.",
            "Sleep timer (15/30/45/60 minutes, your own custom time, or end of video) with a visible countdown and cancel; playback stops when the time is over.",
            "Ambient mode: a soft colour glow from the video spreads around the player (turn it off in the player settings or Settings).",
            "Playlists play like YouTube: open a playlist, Play all plays everything one after another with the queue visible — tap any item to jump to it. Home shows 4 videos across on wide screens (landscape / tablet).",
        ),
        "2.0.0" to listOf(
            "The mini player now stays where you leave it: drag it anywhere on the screen and it stays small — it no longer jumps back to the full player or fullscreen. Tap it to open the full player again.",
        ),
        "1.0.11" to listOf(
            "Fullscreen video now fills the whole screen, edge to edge — no more black borders around the picture.",
            "Press and hold on the video to play at 2x speed while you hold; let go and it goes back to the normal speed. A small \"2x\" sign shows at the top.",
            "While holding, drag right or left to move forward or back in the video; the new time and the change (like +0:25) show while you drag.",
            "Pinch to zoom in fullscreen: a small pinch out fills the screen, pinch more to zoom in steps (1.25x to 3x), pinch in to go back to Original.",
            "Double-tap to skip 10 seconds now adds up (10, 20, 30 seconds…) and the text always goes away by itself — it no longer gets stuck on screen.",
            "Swipe up/down on the video no longer changes volume or brightness — use the phone's own buttons and brightness. Swipe down still makes the player small, swipe up still goes fullscreen.",
            "New look like the YouTube app: flat dark and light colours, full-width video cards, a Shorts shelf, a simple bottom bar, a cleaner player page and loading placeholders.",
            "Channel pages now have Videos, Shorts and Playlists tabs; open a playlist to play all of it or any video in it.",
            "Downloads now show every quality the video really has, up to 4K (2160p), with the approximate size. Above 1080p the video is saved as a WebM file in your Gallery.",
        ),
        "1.0.10" to listOf(
            "This update fixes Google sign-in on the Mac version of NexaTube: the sign-in page now opens inside the NexaTube window itself (also with a second monitor connected or in full screen), and after you sign in it closes by itself and your account picture appears. The phone app works the same as 1.0.9.",
        ),
        "1.0.9" to listOf(
            "This update fixes the computer versions of NexaTube: on Mac, Sign in now really opens Google's sign-in page; on Windows, updates now install by themselves and NexaTube opens again on the new version (no Next buttons); the reload button at the top of Home is gone. The phone app works the same as 1.0.8.",
        ),
        "1.0.8" to listOf(
            "This update fixes Google sign-in on the computer versions of NexaTube (Windows, Mac, Linux): sign-in now happens inside the app, like on the phone. The phone app works the same as 1.0.7.",
        ),
        "1.0.7" to listOf(
            "Google sign-in on the phone fixed: the sign-in page now opens with a proper browser identity, the keyboard no longer hides Google's email / password box, and if Google still refuses the phone's browser part you get a clear message with Try again (and what to update).",
            "Your YouTube account picture: after sign-in, Library › YouTube account shows your profile picture, name and @handle. Tap the picture for Sign out, Add account and Switch account — you can keep more than one Google account and switch any time.",
            "Tap Home again while on Home to jump to the top and load a fresh feed; tap Shorts again while on Shorts for a new set of Shorts.",
            "Shorts now have Comments and Share buttons on every Short (Share sends the youtube.com/shorts link).",
            "Comments: while you type, the write box now sits right above the keyboard, and the comments panel reaches the bottom edge (no gap under it).",
        ),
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
        "2.2.1" to listOf(
            "TV-তে ছোট জানালা ঠিক করা হয়েছে: PiP না থাকা TV-তে হোমে গেলে ভিডিও ছোট ভাসমান জানালায় থাকবে (Settings থেকে অন্য অ্যাপের ওপরে দেখানোর অনুমতি দিন)।",
        ),
        "2.2.0" to listOf(
            "স্মার্ট টিভি রিমোট ঠিকমতো ঠিক করা হয়েছে: ওপর/নিচ চাপলে এখন মূল পেজের ভিডিওগুলোতে যাওয়া যাবে আর পেজও সঙ্গে স্ক্রল হবে — ওপরের মেনু আর নিচের বারের মধ্যে লাফালাফি আর নয়।",
            "ছোট জানালা (PiP) ঠিক করা হয়েছে: ভিডিও চলার সময় অ্যাপ ছেড়ে গেলে ছোট ভাসমান জানালায় চলতে থাকবে, সরানো ও ছোট-বড় করা যাবে।",
            "সমস্যা জানালে: আপনার জানানো সমস্যা ঠিক হলে এই ডিভাইসেই NexaTube নিজে নোটিফিকেশন দিয়ে জানিয়ে দেবে — যোগাযোগের তথ্য লাগবে না।",
        ),
        "2.1.9" to listOf(
            "মূল পেজে এয়ার মাউস ও টিভি রিমোটের নেভিগেশন ঠিক করা হয়েছে: দিকের বোতাম চাপলেই লাল রিং দেখিয়ে দেবে আপনি কোথায় আছেন; OK চাপলেই ভিডিও খুলবে।",
            "টিভি বক্সেও চলবে — NexaTube এখন টিভির লঞ্চারেও দেখা যাবে।",
        ),
        "2.1.8" to listOf(
            "নতুন স্প্ল্যাশ স্ক্রিন — নিচের দিকে Nexa Software Hub-এর ব্র্যান্ডিং।",
            "ডার্ক/লাইট এখন ফোনের সঙ্গে নিজে নিজে মিলবে — স্প্ল্যাশ স্ক্রিন আর পুরো অ্যাপেই; চাইলে Settings থেকে নিজে ডার্ক বা লাইট ঠিক করে রাখতে পারবেন।",
        ),
        "2.1.7" to listOf(
            "নতুন স্প্ল্যাশ স্ক্রিন: NexaTube লোগোর সঙ্গে Nexa Software Hub লোগো — A product of Nexa Software Hub।",
            "About-এ ডেভেলপারের নতুন ছবি।",
            "আপডেট নোটিফিকেশন: অ্যাপ বন্ধ থাকলেও NexaTube এখন ব্যাকগ্রাউন্ডে নতুন ভার্সন খুঁজবে, আর NexaTube লোগোসহ নোটিফিকেশনে জানিয়ে দেবে। ট্যাপ করলেই আপডেট পপআপ খুলবে।",
            "আপডেট আরও পরিষ্কার: Update চাপলে ডাউনলোডের প্রগ্রেস বার অ্যাপের ভেতরে আর নোটিফিকেশন বারেও দেখা যাবে; শেষ হলে Android-এর ইনস্টল স্ক্রিন নিজে থেকেই খুলবে।",
            "এখন প্রতিটি NexaTube নোটিফিকেশনে NexaTube লোগো থাকবে — স্ট্যাটাস বারে ছোট আইকন আর নোটিফিকেশনের ভেতরে রঙিন লোগো।",
        ),
        "2.1.6" to listOf(
            "ভিডিও অনেক তাড়াতাড়ি শুরু হয়: সব ডিভাইসে প্রথম ছবি আসার আগের অপেক্ষা কমেছে।",
            "স্ক্রল ও প্লেব্যাক আরও মসৃণ: ভারী গ্লাস-ব্লার লেয়ার সরানো হয়েছে, ছবি সঠিক মাপে লোড হয়।",
            "সব জায়গায় বড় ও পরিষ্কার আইকন — ওপরের বার, কার্ড, সার্চ, প্লেয়ার ও সেটিংসে।",
            "স্ক্রল করার সময় নিচের বার আর ভিডিও ঢেকে রাখে না।",
            "লম্বা (পোর্ট্রেট) ফুলস্ক্রিনে এখন পুরো ভিডিও কালো বারসহ দেখা যায়, জুম বা কাটা হয় না।",
        ),
        "2.1.1" to listOf(
            "ডেস্কটপ ঠিক করা হয়েছে: পেজ এখন ঠিকমতো স্ক্রল হবে — হোমে স্ক্রল করলে আরও ভিডিও আসবে, সেটিংসসহ সব পেজ স্ক্রল হবে, আর পেজ পাশের দিকে সরে যাবে না। হোম, শর্টস, মিউজিক ট্যাব বদলানো এখন দ্রুত ও মসৃণ, আর লোগোর পাশের বাড়তি মেনু বোতামটি সরিয়ে দেওয়া হয়েছে — সাইডবার বড়-ছোট করতে লোগোতে ক্লিক করুন। ফোনের অ্যাপে ভার্সন নম্বর ছাড়া আর কিছু বদলায়নি।",
        ),
        "2.1.0" to listOf(
            "নতুন Design A Crystal Clear চেহারা ডার্ক ও লাইটে: পরিষ্কার নিরপেক্ষ গ্লাস, ভাসমান ক্যাপসুল ট্যাব বার আর আলাদা গোল সার্চ বোতাম, উপরে ফ্রস্টেড বার। লাল রং শুধু যেখানে সিলেক্ট করা সেখানেই দেখাবে।",
            "ছোট প্লেয়ার এখন ছোট ভাসমান পপআপ, শুধু ভিডিও — কোনো টাইটেল নেই। যেকোনো জায়গায় টেনে নিন, নিচের কোণা টেনে ছোট-বড় করুন, ট্যাপ করলে পুরো প্লেয়ার খুলবে। টানার সময় কখনো ফুল স্ক্রিনে যাবে না।",
            "ভয়েস সার্চ: সার্চে মাইক্রোফোন চাপ দিয়ে বলুন — ফোন সাপোর্ট করলে বাংলা বা ইংরেজি নিজে থেকে বুঝবে, না করলে বাংলা / English বেছে নেওয়া যাবে।",
            "কমেন্ট এক ট্যাপে বাংলায় অনুবাদ করা যাবে, আবার মূল লেখায় ফিরে যাওয়া যাবে।",
            "স্লিপ টাইমার (১৫/৩০/৪৫/৬০ মিনিট, নিজের মতো সময়, অথবা ভিডিও শেষ হলে): বাকি সময় দেখা যাবে, বাতিলও করা যাবে; সময় শেষ হলে চালানো থেমে যাবে।",
            "অ্যাম্বিয়েন্ট মোড: ভিডিওর রঙের নরম আভা প্লেয়ারের চারপাশে ছড়িয়ে পড়বে (প্লেয়ারের সেটিংস বা Settings থেকে বন্ধ করা যাবে)।",
            "প্লেলিস্ট YouTube-এর মতো চলবে: প্লেলিস্ট খুলে 'সব চালান' দিলে একটার পর একটা চলবে, কিউ দেখা যাবে — যেকোনোটিতে ট্যাপ করলেই সেটিতে যাবে। বড় স্ক্রিনে (ল্যান্ডস্কেপ / ট্যাবলেট) হোমে পাশাপাশি ৪টি ভিডিও দেখাবে।",
        ),
        "2.0.0" to listOf(
            "ছোট প্লেয়ার এখন যেখানে রাখবেন সেখানেই থাকে: স্ক্রিনের যেকোনো জায়গায় টেনে নিলে ছোটই থাকে — আর নিজে থেকে বড় প্লেয়ার বা ফুল স্ক্রিনে চলে যায় না। ওপরে ট্যাপ করলে আবার পুরো প্লেয়ার খোলে।",
        ),
        "1.0.11" to listOf(
            "পূর্ণ স্ক্রিনে ভিডিও এখন পুরো স্ক্রিন জুড়ে দেখায় — ছবির চারপাশে আর কালো ফাঁকা থাকে না।",
            "ভিডিওর ওপর চেপে ধরে রাখলে যতক্ষণ ধরে রাখবেন ততক্ষণ ২x গতিতে চলবে; ছেড়ে দিলে আগের গতিতে ফিরবে। ওপরে ছোট \"2x\" চিহ্ন দেখায়।",
            "চেপে ধরা অবস্থায় ডানে বা বাঁয়ে টানলে ভিডিও সামনে বা পেছনে যায়; টানার সময় নতুন সময় আর কতটা সরল (যেমন +0:25) দেখায়।",
            "পূর্ণ স্ক্রিনে দুই আঙুলে জুম: একটু ছড়ালে পুরো স্ক্রিন ভরে যায়, আরও ছড়ালে ধাপে ধাপে বড় হয় (১.২৫x থেকে ৩x), চাপলে আবার আসল মাপে (Original) ফেরে।",
            "দুবার ট্যাপে ১০ সেকেন্ড সরানো এখন যোগ হতে থাকে (১০, ২০, ৩০ সেকেন্ড…) আর লেখাটা সবসময় নিজে থেকে চলে যায় — আর স্ক্রিনে আটকে থাকে না।",
            "ভিডিওর ওপর উপরে/নিচে টানলে আর শব্দ বা আলো বদলায় না — ফোনের নিজের বোতাম ও আলো ব্যবহার করুন। নিচে টানলে প্লেয়ার ছোট হয়, উপরে টানলে পূর্ণ স্ক্রিন — আগের মতোই।",
            "ইউটিউব অ্যাপের মতো নতুন চেহারা: সাদামাটা ডার্ক ও লাইট রং, পুরো চওড়া ভিডিও কার্ড, শর্টসের সারি, সহজ নিচের বার, পরিষ্কার প্লেয়ার পেজ আর লোড হওয়ার সময় ধূসর জায়গা।",
            "চ্যানেল পেজে এখন ভিডিও, শর্টস আর প্লেলিস্ট ট্যাব; প্লেলিস্ট খুলে সব একসাথে বা যেকোনো ভিডিও চালানো যায়।",
            "ডাউনলোডে এখন ভিডিওর আসল সব মান দেখায়, ৪K (২১৬০p) পর্যন্ত, আনুমানিক সাইজসহ। ১০৮০p-এর ওপরে ভিডিওটি WebM ফাইল হিসেবে গ্যালারিতে যায়।",
        ),
        "1.0.10" to listOf(
            "এই আপডেটে Mac-এর NexaTube-এ Google সাইন-ইন ঠিক করা হয়েছে: সাইন-ইন পেজ এখন NexaTube-এর নিজের উইন্ডোর ভেতরেই খোলে (দ্বিতীয় মনিটর লাগানো থাকলে বা ফুল স্ক্রিনেও), আর সাইন ইন শেষ হলে নিজে থেকেই বন্ধ হয়ে আপনার অ্যাকাউন্টের ছবি দেখায়। ফোনের অ্যাপ ১.০.৯-এর মতোই কাজ করে।",
        ),
        "1.0.9" to listOf(
            "এই আপডেটে কম্পিউটারের NexaTube ঠিক করা হয়েছে: Mac-এ Sign in চাপলে এখন সত্যিই Google-এর সাইন-ইন পেজ খোলে; Windows-এ আপডেট এখন নিজে থেকেই ইনস্টল হয়ে নতুন ভার্সনে খোলে (Next চাপতে হয় না); Home-এর উপরের রিলোড বোতাম সরানো হয়েছে। ফোনের অ্যাপ ১.০.৮-এর মতোই কাজ করে।",
        ),
        "1.0.8" to listOf(
            "এই আপডেটে কম্পিউটারের NexaTube-এ (Windows, Mac, Linux) Google সাইন-ইন ঠিক করা হয়েছে: সাইন ইন এখন ফোনের মতোই অ্যাপের ভেতরে হয়। ফোনের অ্যাপ ১.০.৭-এর মতোই কাজ করে।",
        ),
        "1.0.7" to listOf(
            "ফোনে Google সাইন-ইন ঠিক করা হয়েছে: সাইন-ইন পাতা এখন সঠিক ব্রাউজার পরিচয়ে খোলে, কিবোর্ড আর Google-এর ইমেইল / পাসওয়ার্ডের ঘর ঢেকে দেয় না, আর Google তবুও ফোনের ব্রাউজার অংশটি না নিলে পরিষ্কার বার্তা আর 'আবার চেষ্টা করুন' দেখাবে (কী আপডেট করতে হবে তাও)।",
            "আপনার YouTube অ্যাকাউন্টের ছবি: সাইন ইনের পর লাইব্রেরি › YouTube অ্যাকাউন্টে আপনার প্রোফাইল ছবি, নাম আর @হ্যান্ডেল দেখাবে। ছবিতে চাপ দিলে সাইন আউট, অ্যাকাউন্ট যোগ করুন আর অ্যাকাউন্ট বদলান — একাধিক Google অ্যাকাউন্ট রেখে যেকোনো সময় বদলাতে পারবেন।",
            "হোমে থাকা অবস্থায় আবার হোমে চাপ দিলে একদম ওপরে গিয়ে নতুন ফিড আসবে; শর্টসে থাকা অবস্থায় আবার শর্টসে চাপ দিলে নতুন একসেট শর্টস আসবে।",
            "প্রতিটি শর্টসে এখন কমেন্ট আর শেয়ার বোতাম আছে (শেয়ারে youtube.com/shorts লিংক যায়)।",
            "কমেন্ট: লেখার সময় লেখার ঘরটি এখন ঠিক কিবোর্ডের ওপরে থাকে, আর কমেন্টের প্যানেল একদম নিচ পর্যন্ত যায় (নিচে কোনো ফাঁক নেই)।",
        ),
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
        // Boss rule: What's new is English only for users in many countries.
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
        icon = { Image(painterResource(R.drawable.nexatube_mark), "NexaTube logo", Modifier.height(34.dp)) },
        title = { Text(tr("নতুন আপডেট এসেছে", "Update available")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("NexaTube ${num(r.version)} এসেছে। আপনার কাছে আছে ${num(Updater.currentVersion)}।", "NexaTube ${r.version} is out. You have ${Updater.currentVersion}."),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val lines = ReleaseNotes.fromMarkdown(r.notes).ifEmpty { ReleaseNotes.forVersion(r.version) }
                if (lines.isNotEmpty()) { Text("What's new", style = MaterialTheme.typography.titleSmall); NotesList(lines) }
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
        title = { Text("What's New in $v") },
        text = { NotesList(lines) },
        confirmButton = { Button(onClick = { version = null }) { Text(tr("ঠিক আছে", "Got it")) } },
    )
}


/**
 * 2.1.7: while an update downloads, the progress bar stays in front of the user
 * (popup → progress → Android's install prompt), like Nexa TG Drive.
 */
@Composable
fun UpdateProgressDialog() {
    val st by Updater.state.collectAsState()
    val ctx = LocalContext.current
    when (val s = st) {
        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            icon = { Image(painterResource(R.drawable.nexatube_mark), "NexaTube logo", Modifier.height(34.dp)) },
            title = { Text(tr("NexaTube ${num(s.release.version)} ডাউনলোড হচ্ছে", "Downloading NexaTube ${s.release.version}")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    Text("${num((s.progress * 100).toInt())}%",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(tr("ডাউনলোড শেষ হলে ইনস্টল স্ক্রিন নিজে থেকেই খুলবে।", "When the download finishes, the install screen opens by itself."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { Updater.cancelDownload(ctx) }) { Text(tr("বাতিল", "Cancel")) } },
        )
        is UpdateState.ReadyToInstall -> AlertDialog(
            onDismissRequest = {},
            icon = { Image(painterResource(R.drawable.nexatube_mark), "NexaTube logo", Modifier.height(34.dp)) },
            title = { Text(tr("ইনস্টলের জন্য তৈরি", "Ready to install")) },
            text = { Text(tr("NexaTube ${num(s.release.version)} ডাউনলোড শেষ। ইনস্টল করতে নিচের বোতাম চাপুন।",
                "NexaTube ${s.release.version} has downloaded. Tap Install to finish updating.")) },
            confirmButton = { Button(onClick = { Updater.install(ctx, s.file) }) { Text(tr("ইনস্টল করুন", "Install")) } },
            dismissButton = { TextButton(onClick = { Updater.hideReady() }) { Text(tr("পরে", "Later")) } },
        )
        else -> {}
    }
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
