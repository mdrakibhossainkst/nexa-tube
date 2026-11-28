package com.nexa.tube.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nexa.tube.NexaApp
import com.nexa.tube.data.InnerTube
import com.nexa.tube.ui.Nav
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import kotlinx.coroutines.launch

/**
 * "Import from YouTube".
 *
 * v1.0.0 opened Google's sign-in page in a WebView that pretended to be desktop Chrome. Google
 * compares that claim with what the view really is and refused ("This browser or app may not
 * be secure"). Now:
 *  1. The sign-in page runs with the phone's own mobile browser identity (no fake desktop
 *     identity). As soon as Google hands back the YouTube session, NexaTube reads the list
 *     straight from YouTube (the same request youtube.com/feed/channels makes) and wipes every
 *     cookie. No page scraping, no scrolling.
 *  2. If Google still refuses on some phone, the same window offers the route that always works:
 *     Google Takeout opens in the phone's real browser (where the user is already signed in),
 *     and the downloaded subscriptions file is picked right here.
 */
object YouTubeImport {
    val open = mutableStateOf(false)
    const val START = "https://accounts.google.com/ServiceLogin?service=youtube&passive=true&continue=" +
        "https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26next%3Dhttps%253A%252F%252Fm.youtube.com%252F"
    const val TAKEOUT = "https://takeout.google.com/takeout/custom/youtube"

    fun clearWebData(wv: WebView?) {
        runCatching { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() }
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching { wv?.clearCache(true); wv?.clearHistory(); wv?.clearFormData() }
    }

    private fun youtubeCookies(): String? {
        val cm = CookieManager.getInstance()
        return listOf("https://www.youtube.com", "https://m.youtube.com", "https://youtube.com")
            .mapNotNull { cm.getCookie(it) }.firstOrNull { it.contains("SAPISID=") || it.contains("__Secure-3PAPISID=") }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    fun Window() {
        if (!open.value) return
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val importFile = rememberSubscriptionImport()
        var status by remember { mutableStateOf(tr("Google অ্যাকাউন্টে সাইন ইন করুন। NexaTube আপনার পাসওয়ার্ড দেখে না বা কোথাও পাঠায় না — তালিকা নেওয়ার সাথে সাথে সাইন-ইন মুছে ফেলা হয়।",
            "Sign in to your Google account. NexaTube never sees or sends your password — the sign-in is wiped as soon as the list is read.")) }
        var webRef by remember { mutableStateOf<WebView?>(null) }
        var reading by remember { mutableStateOf(false) }
        var blocked by remember { mutableStateOf(false) }
        fun close() { clearWebData(webRef); webRef?.destroy(); webRef = null; open.value = false }

        fun readList() {
            if (reading) return
            val cookie = youtubeCookies() ?: return
            reading = true
            status = tr("সাইন ইন হয়েছে — চ্যানেলগুলো আনা হচ্ছে…", "Signed in — getting your channels…")
            scope.launch {
                runCatching {
                    InnerTube.signedInSubscriptions(cookie) { n -> scope.launch { status = tr("চ্যানেল আনা হচ্ছে… ${num(n)}টি", "Getting your channels… $n") } }
                }.onSuccess { l ->
                    val added = NexaApp.library.importSubscriptions(l)
                    Nav.toast.value = if (l.isEmpty()) tr("কোনো সাবস্ক্রিপশন পাওয়া যায়নি", "No subscriptions found")
                        else tr("${num(l.size)}টি চ্যানেল পাওয়া গেছে, নতুন ${num(added)}টি যোগ হলো", "Found ${l.size} channels, added $added new")
                    close()
                }.onFailure {
                    reading = false
                    blocked = true
                    status = tr("তালিকা আনা গেল না। আবার চেষ্টা করুন, অথবা নিচের Google Takeout পথটি ব্যবহার করুন।", "Couldn't get the list. Try again, or use the Google Takeout way below.")
                }
            }
        }

        Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { close() }) { Icon(Icons.Rounded.Close, tr("বন্ধ", "Close")) }
                        Text(tr("YouTube থেকে আনুন", "Import from YouTube"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (reading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(14.dp))
                    }
                    Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp, vertical = 8.dp))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
                            clearWebData(null)
                            WebView(c).apply {
                                webRef = this
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                // The phone's real mobile browser identity (only the embedded-view marker removed);
                                // never a fake desktop identity, which Google detects and blocks.
                                settings.userAgentString = settings.userAgentString.replace("; wv", "")
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView, url: String) {
                                        val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
                                        if (host.endsWith("youtube.com")) readList()
                                        if (url.contains("/signin/rejected") || url.contains("disallowed_useragent")) {
                                            blocked = true
                                            status = tr("Google এই ফোনে এখানে সাইন ইন করতে দিচ্ছে না। নিচের Google Takeout পথটি ব্যবহার করুন — এটি সবসময় কাজ করে।",
                                                "Google won't allow sign-in here on this phone. Use the Google Takeout way below — it always works.")
                                        }
                                    }
                                }
                                loadUrl(START)
                            }
                        })
                    }
                    // The route that always works, always visible (highlighted when Google refuses).
                    Surface(color = if (blocked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(tr("সাইন ইন কাজ না করলে: Google Takeout", "If sign-in doesn't work: Google Takeout"), style = MaterialTheme.typography.titleSmall)
                            Text(tr("১) 'Takeout খুলুন' আপনার ব্রাউজারে Takeout খুলবে (শুধু YouTube) → 'All YouTube data included'-এ শুধু subscriptions রাখুন → Export।\n২) ফাইল তৈরি হলে ডাউনলোড হওয়া .zip ফাইলটিই এখানে বেছে নিন।",
                                "1) 'Open Takeout' opens it in your browser (YouTube only) → under 'All YouTube data included' keep only subscriptions → Export.\n2) When it's ready, pick the downloaded .zip right here."),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TAKEOUT)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) {
                                    Text(tr("Takeout খুলুন", "Open Takeout"))
                                }
                                OutlinedButton(onClick = { importFile() }) {
                                    Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                                    Text(tr("ফাইল বেছে নিন", "Choose file"))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
