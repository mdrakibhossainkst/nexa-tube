package com.nexa.tube.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.nexa.tube.NexaApp
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.Palette
import com.nexa.tube.data.Settings
import com.nexa.tube.data.ThemeMode
import com.nexa.tube.security.AppLock
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.Screen
import com.nexa.tube.ui.components.*
import com.nexa.tube.ui.theme.accentOf
import com.nexa.tube.util.num
import kotlinx.coroutines.launch

private fun upd(f: (Settings) -> Settings) = NexaApp.settings.update(f)

fun paletteName(p: Palette) = when (p) {
    Palette.CORAL -> tr2("কোরাল লাল", "Coral")
    Palette.OCEAN -> tr2("সমুদ্র নীল", "Ocean")
    Palette.FOREST -> tr2("বন সবুজ", "Forest")
    Palette.LAVENDER -> tr2("ল্যাভেন্ডার", "Lavender")
    Palette.SUNSET -> tr2("সূর্যাস্ত কমলা", "Sunset")
}
/** 1.0.6: mobile-data quality picker value; 0 = same as Wi-Fi. */
private fun mobileQualityLabel(q: Int) = if (q <= 0) tr2("ওয়াই-ফাইয়ের মতোই", "Same as Wi-Fi") else com.nexa.tube.util.num(q) + "p"
private fun tr2(bn: String, en: String) = com.nexa.tube.util.tr(bn, en)
private fun tr(bn: String, en: String) = com.nexa.tube.util.tr(bn, en)

@Composable
private fun <T> ChoiceDialog(title: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { (v, label) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = v == selected, onClick = { onPick(v); onClose() })
                        TextButton(onClick = { onPick(v); onClose() }) { Text(label, color = MaterialTheme.colorScheme.onSurface) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("বন্ধ", "Close")) } },
    )
}

@Composable
fun PinDialog(title: String, onDone: (String) -> Unit, onClose: () -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val ok = a.length in 4..8 && a.all { it.isDigit() } && a == b
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(a, { a = it.filter(Char::isDigit).take(8) }, label = { Text(tr("নতুন PIN (৪–৮ সংখ্যা)", "New PIN (4–8 digits)")) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(b, { b = it.filter(Char::isDigit).take(8) }, label = { Text(tr("আবার লিখুন", "Repeat PIN")) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onDone(a); onClose() }) { Text(tr("সংরক্ষণ", "Save")) } },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("বাতিল", "Cancel")) } },
    )
}

@Composable
fun VerifyPinDialog(title: String, hash: String?, onOk: () -> Unit, onClose: () -> Unit) {
    var a by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            OutlinedTextField(a, { a = it.filter(Char::isDigit).take(8); wrong = false }, label = { Text("PIN") }, isError = wrong,
                supportingText = { if (wrong) Text(tr("PIN ঠিক হয়নি", "Wrong PIN")) },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
        },
        confirmButton = { TextButton(onClick = { if (AppLock.check(a, hash)) { onOk(); onClose() } else wrong = true }) { Text(tr("ঠিক আছে", "OK")) } },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("বাতিল", "Cancel")) } },
    )
}

@Composable
fun SettingsScreen(contentPadding: PaddingValues) {
    val s by NexaApp.settings.state.collectAsState()
    var dialog by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    var cacheTick by remember { mutableIntStateOf(0) }
    var confirmCache by remember { mutableStateOf(false) }
    var clearingCache by remember { mutableStateOf(false) }
    val cacheScope = rememberCoroutineScope()
    val qualities = listOf(144, 240, 360, 480, 720, 1080, 1440, 2160)

    Column(Modifier.fillMaxSize()) {
        TopBar(tr("সেটিংস", "Settings"), contentPadding)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = contentPadding.calculateBottomPadding() + 24.dp)) {
            // header: app logo + name + version
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.nexa.tube.R.drawable.nexatube_mark), null, Modifier.size(52.dp))
                Column(Modifier.padding(start = 14.dp)) {
                    Text("NexaTube", style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
                    Text(tr("ভার্সন ", "Version ") + num(com.nexa.tube.BuildConfig.VERSION_NAME) + tr(" · বিজ্ঞাপন নেই, অ্যাকাউন্ট লাগে না", " · no ads, no account needed"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            SettingsGroup(tr("ভাষা ও চেহারা", "Appearance")) {
                SettingRow(Icons.Rounded.Translate, tr("ভাষা", "Language"), if (s.language == "bn") "বাংলা" else "English", onClick = { dialog = "lang" })
                SettingRow(Icons.Rounded.DarkMode, tr("থিম মোড", "Theme mode"), when (s.themeMode) { ThemeMode.SYSTEM -> tr("ফোনের মতো", "Follow phone"); ThemeMode.LIGHT -> tr("লাইট", "Light"); ThemeMode.DARK -> tr("ডার্ক", "Dark") }, onClick = { dialog = "mode" })
                // 1.0.6: colour theme only once — the row of colour circles (the extra list row is gone).
                Column(Modifier.fillMaxWidth()) {
                SettingRow(Icons.Rounded.Palette, tr("রঙের থিম", "Colour theme"), paletteName(s.palette))
                Row(Modifier.padding(start = 62.dp, end = 16.dp, top = 0.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Palette.values().forEach { p ->
                        val c = if (com.nexa.tube.ui.theme.LocalGlass.current.isDark) accentOf(p).dark else accentOf(p).light
                        Surface(onClick = { upd { it.copy(palette = p) } }, shape = androidx.compose.foundation.shape.CircleShape, color = c, modifier = Modifier.size(if (p == s.palette) 38.dp else 32.dp),
                            border = if (p == s.palette) androidx.compose.foundation.BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else null) {}
                    }
                }
                }
                SettingRow(Icons.Rounded.Public, tr("অঞ্চল (কনটেন্ট)", "Content region"), s.region, onClick = { dialog = "region" })
            }
            SettingsGroup(tr("প্লেয়ার", "Playback")) {
                SettingRow(Icons.Rounded.HighQuality, tr("ওয়াই-ফাইতে ভিডিওর মান", "Video quality on Wi-Fi"), num(s.quality) + "p", onClick = { dialog = "quality" })
                SettingRow(Icons.Rounded.SignalCellularAlt, tr("মোবাইল ডেটায় ভিডিওর মান", "Quality on mobile data"), mobileQualityLabel(s.dataSaverQuality), onClick = { dialog = "dsq" })
                SwitchRow(Icons.Rounded.Headphones, tr("শুধু অডিও মোড", "Audio-only mode"), tr("সব ভিডিও গানের মতো শুধু শব্দে চলবে — ডেটা ও ব্যাটারি বাঁচে", "Every video plays as sound only — saves data and battery"), s.audioOnly) { v -> upd { it.copy(audioOnly = v) } }
                SwitchRow(Icons.Rounded.PlayCircle, tr("ব্যাকগ্রাউন্ডে চালানো", "Background play"), tr("অ্যাপ বন্ধ বা স্ক্রিন অফ থাকলেও চলবে", "Keeps playing with the app closed or screen off"), s.backgroundPlay) { v -> upd { it.copy(backgroundPlay = v) } }
                SwitchRow(Icons.Rounded.PictureInPictureAlt, tr("অটো ছোট জানালা (PiP)", "Auto picture-in-picture"), tr("হোমে গেলে ভিডিও ছোট জানালায় চলবে", "Video keeps playing in a small window when you go home"), s.autoPip) { v -> upd { it.copy(autoPip = v) } }
                SwitchRow(Icons.Rounded.SkipNext, tr("পরেরটি নিজে চালাও", "Autoplay next"), null, s.autoplayNext) { v -> upd { it.copy(autoplayNext = v) } }
                SwitchRow(Icons.Rounded.History, tr("যেখানে থেমেছিলেন সেখান থেকে", "Resume where you left off"), null, s.resumePlayback) { v -> upd { it.copy(resumePlayback = v) } }
                SwitchRow(Icons.Rounded.Swipe, tr("জেসচার", "Gestures"), tr("নিচে টানলে ছোট প্লেয়ার, উপরে টানলে পূর্ণ স্ক্রিন; পূর্ণ স্ক্রিনে নিচে টানলে বের হবে, কিনারায় উপরে টানলে আলো (বাঁ) / শব্দ (ডান); দুবার ট্যাপ = ১০ সেকেন্ড", "Swipe down = mini player, up = fullscreen; in fullscreen swipe down exits, swipe up on the left/right edge = brightness/volume; double-tap = 10 s"), s.gestures) { v -> upd { it.copy(gestures = v) } }
                SettingRow(Icons.Rounded.Speed, tr("ডিফল্ট গতি", "Default speed"), num(s.defaultSpeed.toString()) + "x", onClick = { dialog = "speed" })
                SwitchRow(Icons.Rounded.ClosedCaption, tr("সাবটাইটেল", "Subtitles"), tr("থাকলে নিজে থেকে দেখাবে", "Show automatically when available"), s.subtitles) { v -> upd { it.copy(subtitles = v) } }
                SettingRow(Icons.Rounded.Equalizer, tr("ইকুয়ালাইজার", "Equalizer"), if (s.eqEnabled) tr("চালু", "On") else tr("বন্ধ", "Off"), onClick = { Nav.go(Screen.Equalizer) })
            }
            SettingsGroup(tr("ডাউনলোড", "Downloads")) {
                SettingRow(Icons.Rounded.Download, tr("ডাউনলোড ফাইল", "Downloaded files"), tr("ভিডিও → গ্যালারি (Movies/NexaTube), অডিও → Music/NexaTube", "Video → Gallery (Movies/NexaTube), audio → Music/NexaTube"), onClick = { Nav.go(Screen.Downloads) })
            }
            SettingsGroup(tr("স্টোরেজ", "Storage")) {
                // 1.0.6: cache size + "Clear cache" (downloads, library, settings and the sign-in are never touched).
                val sctx = androidx.compose.ui.platform.LocalContext.current
                val cacheText = cacheBytes?.let { com.nexa.tube.util.AppCache.format(it) } ?: tr("হিসাব হচ্ছে…", "Calculating…")
                SettingRow(Icons.Rounded.Storage, tr("ক্যাশ", "Cache"),
                    tr("$cacheText · থাম্বনেইল ও অস্থায়ী ফাইল। ডাউনলোড, ইতিহাস, প্লেলিস্ট ও সেটিংস মুছবে না।", "$cacheText · thumbnails and temporary files. Downloads, history, playlists and settings are not touched."),
                    trailing = {
                        TextButton(onClick = { confirmCache = true }, enabled = !clearingCache && (cacheBytes ?: 0L) > 0L) {
                            Text(if (clearingCache) tr("মুছছে…", "Clearing…") else tr("ক্যাশ মুছুন", "Clear cache"))
                        }
                    })
                LaunchedEffect(cacheTick) { cacheBytes = runCatching { com.nexa.tube.util.AppCache.size(sctx) }.getOrNull() ?: 0L }
                if (confirmCache) AlertDialog(
                    onDismissRequest = { confirmCache = false },
                    title = { Text(tr("ক্যাশ মুছবেন?", "Clear cache?")) },
                    text = { Text(tr("$cacheText থাম্বনেইল ও অস্থায়ী ফাইল মুছে যাবে; ছবিগুলো পরে আবার লোড হবে। ডাউনলোড করা ভিডিও ও গান, ইতিহাস, প্রিয়, প্লেলিস্ট, সাবস্ক্রিপশন, সেটিংস আর Google সাইন-ইন থাকবে।",
                        "$cacheText of thumbnails and temporary files will be deleted; pictures load again when needed. Downloaded videos and music, history, favourites, playlists, subscriptions, settings and the Google sign-in stay.")) },
                    confirmButton = { TextButton(onClick = {
                        confirmCache = false; clearingCache = true
                        cacheScope.launch {
                            val freed = runCatching { com.nexa.tube.util.AppCache.clear(sctx) }.getOrDefault(0L)
                            clearingCache = false; cacheTick++
                            Nav.toast(tr("${com.nexa.tube.util.AppCache.format(freed)} খালি হলো", "Freed ${com.nexa.tube.util.AppCache.format(freed)}"))
                        }
                    }) { Text(tr("মুছুন", "Clear")) } },
                    dismissButton = { TextButton(onClick = { confirmCache = false }) { Text(tr("বাতিল", "Cancel")) } },
                )
            }
            SettingsGroup(tr("নিরাপত্তা ও পরিবার", "Privacy & lock · Kids mode")) {
                SwitchRow(Icons.Rounded.Lock, tr("অ্যাপ লক", "App lock"), tr("খুলতে PIN বা আঙুলের ছাপ লাগবে", "PIN or fingerprint needed to open"), s.appLock) { v ->
                    when {
                        !v -> dialog = "unlockoff"
                        s.pinHash == null -> dialog = "setpin"
                        else -> upd { it.copy(appLock = true) }
                    }
                }
                if (s.appLock) {
                    SwitchRow(Icons.Rounded.Fingerprint, tr("আঙুলের ছাপ / মুখ", "Fingerprint / face"), null, s.biometric) { v -> upd { it.copy(biometric = v) } }
                    SettingRow(Icons.Rounded.Password, tr("PIN বদলান", "Change PIN"), onClick = { dialog = "setpin" })
                }
                SwitchRow(Icons.Rounded.ChildCare, tr("কিডস মোড", "Kids mode"), tr("শিশুদের উপযোগী কনটেন্ট, প্রতিদিন সময়সীমা ${num(s.kidsLimitMin)} মিনিট", "Kid-friendly content with a daily limit of ${s.kidsLimitMin} min"), s.kidsMode) { v ->
                    when {
                        !v -> dialog = "kidsoff"
                        s.kidsPinHash == null -> dialog = "kidspin"
                        else -> { upd { it.copy(kidsMode = true) }; HomeCache.feed = null }
                    }
                }
                SettingRow(Icons.Rounded.Timer, tr("কিডস মোডের দৈনিক সময়", "Kids daily time limit"), num(s.kidsLimitMin) + tr(" মিনিট", " min"), onClick = { dialog = if (s.kidsMode) "kidsverify_limit" else "kidslimit" })
            }
            SettingsGroup(tr("গোপনীয়তা", "Privacy")) {
                SwitchRow(Icons.Rounded.BarChart, tr("ব্যবহারকারীর সংখ্যা গণনায় অংশ নিন", "Count me in the user count"),
                    tr("দিনে একবার শুধু অ্যাপ ভার্সন, অ্যান্ড্রয়েড ভার্সন, ভাষা ও দেশ পাঠায়। কোনো নাম, অ্যাকাউন্ট বা দেখার ইতিহাস নয়।", "Once a day sends only app version, Android version, language and country. No name, account or watch history."),
                    s.usageStats) { v -> upd { it.copy(usageStats = v) } }
                SettingRow(Icons.Rounded.DeleteForever, tr("সব ইতিহাস, প্রিয় ও প্লেলিস্ট মুছুন", "Delete all history, favourites and playlists"), onClick = { confirmClear = true })
            }
            SettingsGroup(tr("YouTube অ্যাকাউন্ট", "YouTube account")) {
                // 1.0.6: Google sign-in / sign-out / import live in ONE place — the Library tab's "YouTube account" card.
                val ytA = com.nexa.tube.ui.components.YouTubeImport
                SwitchRow(Icons.Rounded.AccountCircle, tr("আমার YouTube অ্যাকাউন্ট ব্যবহার করুন (ইতিহাস ও সুপারিশ)", "Use my YouTube account (history & recommendations)"),
                    if (ytA.signedIn.value) tr("চালু থাকলে হোমে আপনার অ্যাকাউন্টের সুপারিশ আর ইতিহাসে YouTube-এর দেখার ইতিহাস দেখাবে। বন্ধ করলে সব এই ফোনেই তৈরি হবে। সাইন আউট: লাইব্রেরি › YouTube অ্যাকাউন্ট।",
                        "When on, Home shows your account's recommendations and History shows your YouTube watch history. Off = everything is made on this phone. Sign out: Library › YouTube account.")
                    else tr("এখনো সাইন ইন করা নেই — লাইব্রেরি ট্যাবের 'YouTube অ্যাকাউন্ট' থেকে Google দিয়ে সাইন ইন করুন। সাইন ইন না করলে হোমে সাধারণ জনপ্রিয় ভিডিও দেখাবে।",
                        "Not signed in — sign in with Google from the Library tab › YouTube account. Signed out, Home shows the normal popular feed."),
                    s.useYouTubeAccount) { v -> upd { it.copy(useYouTubeAccount = v) } }
            }
            SettingsGroup(tr("অ্যাপ আপডেট", "Updates")) {
                com.nexa.tube.update.UpdateSettingsCard()
            }
            SettingsGroup(tr("অ্যাপ", "App")) {
                SettingRow(Icons.Rounded.Info, tr("অ্যাপ সম্পর্কে", "About"), onClick = { Nav.go(Screen.About) })
            }
        }
    }

    when (dialog) {
        "lang" -> ChoiceDialog(tr("ভাষা", "Language"), listOf("bn" to "বাংলা", "en" to "English"), s.language, { v -> upd { it.copy(language = v) }; InnerTube.hl = v }, { dialog = null })
        "mode" -> ChoiceDialog(tr("থিম মোড", "Theme mode"), listOf(ThemeMode.SYSTEM to tr("ফোনের মতো", "Follow phone"), ThemeMode.LIGHT to tr("লাইট", "Light"), ThemeMode.DARK to tr("ডার্ক", "Dark")), s.themeMode, { v -> upd { it.copy(themeMode = v) } }, { dialog = null })
        "region" -> ChoiceDialog(tr("অঞ্চল", "Region"), listOf("BD" to "Bangladesh", "IN" to "India", "US" to "United States", "GB" to "United Kingdom", "SA" to "Saudi Arabia", "AE" to "UAE", "MY" to "Malaysia", "PK" to "Pakistan"), s.region, { v -> upd { it.copy(region = v) }; InnerTube.gl = v }, { dialog = null })
        "quality" -> ChoiceDialog(tr("ওয়াই-ফাইতে মান", "Quality on Wi-Fi"), qualities.map { it to num(it) + "p" }, s.quality, { v -> upd { it.copy(quality = v) } }, { dialog = null })
        "dsq" -> ChoiceDialog(tr("মোবাইল ডেটায় মান", "Quality on mobile data"), listOf(0, 144, 240, 360, 480, 720, 1080).map { it to mobileQualityLabel(it) }, s.dataSaverQuality, { v -> upd { it.copy(dataSaverQuality = v) } }, { dialog = null })
        "speed" -> ChoiceDialog(tr("ডিফল্ট গতি", "Default speed"), listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).map { it to num(it.toString()) + "x" }, s.defaultSpeed, { v -> upd { it.copy(defaultSpeed = v) } }, { dialog = null })
        "kidslimit" -> ChoiceDialog(tr("প্রতিদিনের সময়", "Daily limit"), listOf(15, 30, 45, 60, 90, 120, 180).map { it to num(it) + tr(" মিনিট", " min") }, s.kidsLimitMin, { v -> upd { it.copy(kidsLimitMin = v) } }, { dialog = null })
        "setpin" -> PinDialog(tr("অ্যাপ লকের PIN", "App lock PIN"), { pin -> upd { it.copy(pinHash = AppLock.hash(pin), appLock = true) } }, { dialog = null })
        "unlockoff" -> VerifyPinDialog(tr("অ্যাপ লক বন্ধ করতে PIN দিন", "Enter PIN to turn off app lock"), s.pinHash, { upd { it.copy(appLock = false) } }, { dialog = null })
        "kidspin" -> PinDialog(tr("অভিভাবকের PIN (কিডস মোড বন্ধ করতে লাগবে)", "Parent PIN (needed to leave kids mode)"), { pin -> upd { it.copy(kidsPinHash = AppLock.hash(pin), kidsMode = true) }; HomeCache.feed = null }, { dialog = null })
        "kidsoff" -> VerifyPinDialog(tr("কিডস মোড বন্ধ করতে অভিভাবকের PIN", "Parent PIN to leave kids mode"), s.kidsPinHash, { upd { it.copy(kidsMode = false) }; HomeCache.feed = null }, { dialog = null })
        "kidsverify_limit" -> VerifyPinDialog(tr("সময় বদলাতে অভিভাবকের PIN", "Parent PIN to change the limit"), s.kidsPinHash, { dialog = "kidslimit" }, { if (dialog == "kidsverify_limit") dialog = null })
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(tr("সব মুছে ফেলবেন?", "Delete everything?")) },
        text = { Text(tr("দেখার ইতিহাস, প্রিয়, প্লেলিস্ট, সাবস্ক্রিপশন ও সার্চ ইতিহাস এই ফোন থেকে মুছে যাবে। ডাউনলোড করা ফাইল থাকবে।", "History, favourites, playlists, subscriptions and searches will be deleted from this phone. Downloaded files stay.")) },
        confirmButton = { TextButton(onClick = { NexaApp.library.clearAll(); HomeCache.feed = null; confirmClear = false }) { Text(tr("মুছুন", "Delete")) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(tr("বাতিল", "Cancel")) } },
    )
}
