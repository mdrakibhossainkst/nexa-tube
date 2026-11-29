package com.nexa.tube.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nexa.tube.NexaApp
import com.nexa.tube.data.ChannelItem
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.NotSignedInException
import com.nexa.tube.ui.Nav
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import kotlinx.coroutines.*
import org.json.JSONObject

/**
 * "Import from YouTube" = sign in with Google (Gmail) once, and the channels you are subscribed to
 * on YouTube come into NexaTube. Nothing else: no files, no Google Takeout.
 *
 *  - Sign-in runs on Google's own page inside NexaTube with the phone's normal mobile browser
 *    identity. The session stays on this phone (like a browser stays signed in), so the next
 *    import - and the automatic re-sync every 12 hours - needs no new sign-in. "Sign out" in the
 *    window and in Settings removes it completely.
 *  - The list is read two ways: (1) directly from YouTube with the session cookies and the same
 *    SAPISIDHASH authorisation youtube.com uses; (2) if YouTube refuses that, from inside the
 *    signed-in page itself (youtube.com/feed/channels) exactly as the page loads it.
 */
object YouTubeImport {
    val open = mutableStateOf(false)
    /** True while this phone holds a YouTube session from an earlier sign-in. */
    val signedIn = mutableStateOf(false)
    /** 1.0.5: changes on every sign-in / sign-out, so account feeds (Home, YouTube history) reload. */
    val session = mutableIntStateOf(0)

    const val START = "https://accounts.google.com/ServiceLogin?service=youtube&passive=true&continue=" +
        "https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26next%3Dhttps%253A%252F%252Fm.youtube.com%252F"
    private const val FEED = "https://m.youtube.com/feed/channels"
    private const val PREFS = "nexa_youtube_import"
    private const val AUTO_SYNC_MS = 12 * 60 * 60 * 1000L

    /**
     * 1.0.6: the ONE way into Google sign-in — every "Sign in" button (comments, YouTube history, …) goes to
     * the Library tab and opens the sign-in window there, the same as Library › YouTube account.
     */
    fun openSignIn() {
        Nav.go(com.nexa.tube.ui.Screen.Library)
        open.value = true
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun youtubeCookies(): String? = runCatching {
        val cm = CookieManager.getInstance()
        listOf("https://www.youtube.com", "https://m.youtube.com", "https://youtube.com")
            .mapNotNull { cm.getCookie(it) }.firstOrNull { it.contains("SAPISID=") || it.contains("__Secure-3PAPISID=") }
    }.getOrNull()

    /** Called once at start: only touches the cookie store when an earlier sign-in was remembered. */
    fun init(c: Context) {
        if (prefs(c).getBoolean("signed_in", false)) signedIn.value = youtubeCookies() != null
    }

    private fun markSignedIn(c: Context) {
        signedIn.value = true
        session.intValue++
        com.nexa.tube.ui.screens.YtHistoryCache.clear()
        runCatching { CookieManager.getInstance().flush() }
        prefs(c).edit().putBoolean("signed_in", true).putLong("last_sync", System.currentTimeMillis()).apply()
    }

    fun signOut(c: Context) {
        runCatching { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() }
        runCatching { WebStorage.getInstance().deleteAllData() }
        prefs(c).edit().clear().apply()
        signedIn.value = false
        session.intValue++
        com.nexa.tube.ui.screens.YtHistoryCache.clear()
    }

    /** Silent re-sync (new subscriptions only) when the app opens, at most every 12 hours. */
    fun autoSync(c: Context) {
        val p = prefs(c)
        if (!p.getBoolean("signed_in", false) || System.currentTimeMillis() - p.getLong("last_sync", 0) < AUTO_SYNC_MS) return
        val cookie = youtubeCookies() ?: return
        p.edit().putLong("last_sync", System.currentTimeMillis()).apply()
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            runCatching { InnerTube.signedInSubscriptions(cookie) }.onSuccess { l -> if (l.isNotEmpty()) NexaApp.library.importSubscriptions(l) }
        }
    }

    /** Merges every channel found in the pages handed back by the signed-in page. */
    private fun parseWebResult(raw: String): List<ChannelItem> {
        val o = JSONObject(raw)
        val pages = o.optJSONArray("pages")
        val out = LinkedHashMap<String, ChannelItem>()
        var loggedOut = false
        if (pages != null) for (i in 0 until pages.length()) {
            val j = runCatching { JSONObject(pages.getString(i)) }.getOrNull() ?: continue
            if (InnerTube.isLoggedOut(j)) loggedOut = true
            InnerTube.extractChannels(j).forEach { out[it.id] = it }
        }
        if (out.isEmpty() && (loggedOut || o.optBoolean("noAuth") || o.opt("loggedIn") == false)) throw NotSignedInException()
        return out.values.toList()
    }

    /** Runs inside youtube.com/feed/channels: the page's own ytcfg + session, same requests the page makes. */
    private val READ_JS = """
(function(){
 var B=window.NexaImport;
 function fail(e){try{B.fail(String(e&&e.message||e))}catch(x){}}
 try{
  var cfg=window.ytcfg;
  var get=function(k){try{return cfg&&cfg.get?cfg.get(k):(cfg&&cfg.data_?cfg.data_[k]:null)}catch(e){return null}};
  var ctx=get('INNERTUBE_CONTEXT'), key=get('INNERTUBE_API_KEY'), loggedIn=get('LOGGED_IN');
  var out=[];
  var init=window.ytInitialData; if(typeof init==='string'){try{init=JSON.parse(init)}catch(e){init=null}}
  if(init) out.push(JSON.stringify(init));
  var m=document.cookie.match(/(?:^|;\s*)(SAPISID|__Secure-3PAPISID)=([^;]+)/);
  var sid=m?m[2]:null;
  if(!ctx||!sid){B.done(JSON.stringify({pages:out,loggedIn:loggedIn,noAuth:!sid}));return;}
  function hex(b){return Array.prototype.map.call(new Uint8Array(b),function(x){return('0'+x.toString(16)).slice(-2)}).join('')}
  function auth(){var t=Math.floor(Date.now()/1000);return crypto.subtle.digest('SHA-1',new TextEncoder().encode(t+' '+sid+' '+location.origin)).then(function(b){return 'SAPISIDHASH '+t+'_'+hex(b)})}
  function findCont(o){var tok=null;(function w(n){if(!n||typeof n!=='object')return;if(Array.isArray(n)){for(var i=0;i<n.length;i++)w(n[i]);return}for(var k in n){var v=n[k];if(k==='continuationCommand'&&v&&v.token)tok=v.token;else if(k==='nextContinuationData'&&v&&v.continuation)tok=v.continuation;else w(v)}})(o);return tok}
  function browse(body){return auth().then(function(a){return fetch('/youtubei/v1/browse?prettyPrint=false'+(key?'&key='+key:''),{method:'POST',credentials:'include',headers:{'Content-Type':'application/json','Authorization':a,'X-Origin':location.origin,'X-Goog-AuthUser':'0','X-Youtube-Bootstrap-Logged-In':'true'},body:JSON.stringify(body)})}).then(function(r){return r.json()})}
  var pages=0;
  function finish(){B.done(JSON.stringify({pages:out,loggedIn:loggedIn}))}
  function step(tok){if(!tok||pages>=60){finish();return}browse({context:ctx,continuation:tok}).then(function(j){out.push(JSON.stringify(j));pages++;step(findCont(j))}).catch(function(){finish()})}
  browse({context:ctx,browseId:'FEchannels'}).then(function(j){out.push(JSON.stringify(j));pages++;step(findCont(j))}).catch(function(e){if(out.length){step(findCont(init))}else fail(e)});
 }catch(e){fail(e)}
})();
""".trimIndent()

    private enum class Phase { SIGNIN, READING, EMPTY, ERROR }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    @Composable
    fun Window() {
        if (!open.value) return
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        var phase by remember { mutableStateOf(if (youtubeCookies() != null) Phase.READING else Phase.SIGNIN) }
        var count by remember { mutableIntStateOf(0) }
        var errorText by remember { mutableStateOf("") }
        var webRef by remember { mutableStateOf<WebView?>(null) }
        var job by remember { mutableStateOf<Job?>(null) }
        // Web-route plumbing: the page load and the in-page script both report here.
        val webResult = remember { mutableStateOf<CompletableDeferred<String>?>(null) }
        val webReading = remember { mutableStateOf(false) }
        val phaseNow = rememberUpdatedState(phase)

        fun close() { job?.cancel(); webRef?.stopLoading(); webRef?.destroy(); webRef = null; open.value = false }

        fun done(l: List<ChannelItem>) {
            markSignedIn(ctx)
            if (l.isEmpty()) { phase = Phase.EMPTY; return }
            val added = NexaApp.library.importSubscriptions(l)
            Nav.toast.value = tr("${num(l.size)}টি চ্যানেল পাওয়া গেছে, নতুন ${num(added)}টি যোগ হলো", "Found ${l.size} channels, added $added new")
            close()
        }

        suspend fun readInPage(): List<ChannelItem> {
            val wv = webRef ?: throw java.io.IOException("no page")
            val d = CompletableDeferred<String>()
            webResult.value = d
            webReading.value = true
            wv.loadUrl(FEED)
            val raw = try { withTimeout(60_000) { d.await() } } finally { webReading.value = false; webResult.value = null }
            return withContext(Dispatchers.Default) { parseWebResult(raw) }
        }

        fun startSignIn() {
            phase = Phase.SIGNIN
            webRef?.loadUrl(START)
        }

        fun read() {
            if (job?.isActive == true) return
            phase = Phase.READING; count = 0
            job = scope.launch {
                var notSignedIn = false
                var list: List<ChannelItem>? = null
                // 1) straight from YouTube (two tries: right after sign-in the session may need a moment)
                for (attempt in 0..1) {
                    val cookie = youtubeCookies() ?: break
                    val r = runCatching { InnerTube.signedInSubscriptions(cookie) { n -> scope.launch { count = n } } }
                    r.onSuccess { list = it }
                    r.onFailure { if (it is NotSignedInException) notSignedIn = true }
                    if (list?.isNotEmpty() == true) break
                    if (attempt == 0) delay(1500)
                }
                // 2) from inside the signed-in YouTube page itself
                if (list.isNullOrEmpty()) {
                    val r = runCatching { readInPage() }
                    r.onSuccess { if (it.isNotEmpty() || list == null) list = it; notSignedIn = false }
                    r.onFailure { e -> if (e is NotSignedInException) notSignedIn = true }
                }
                ensureActive()
                val l = list
                when {
                    l != null && !(l.isEmpty() && notSignedIn) -> done(l)
                    notSignedIn -> { signedIn.value = false; startSignIn() }
                    else -> {
                        errorText = tr("এই মুহূর্তে চ্যানেলের তালিকা আনা গেল না। ইন্টারনেট সংযোগ দেখে আবার চেষ্টা করুন।",
                            "Couldn't get your channel list right now. Check the internet connection and try again.")
                        phase = Phase.ERROR
                    }
                }
            }
        }

        LaunchedEffect(Unit) { if (phase == Phase.READING) read() }

        Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { close() }) { Icon(Icons.Rounded.Close, tr("বন্ধ", "Close")) }
                        Text(tr("YouTube থেকে আনুন", "Import from YouTube"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (signedIn.value || phase != Phase.SIGNIN) TextButton(onClick = { job?.cancel(); signOut(ctx); startSignIn() }) { Text(tr("সাইন আউট", "Sign out")) }
                        Spacer(Modifier.width(6.dp))
                    }
                    if (phase == Phase.SIGNIN) Text(
                        tr("আপনার Gmail / Google অ্যাকাউন্ট দিয়ে একবার সাইন ইন করুন — YouTube-এ যেসব চ্যানেল সাবস্ক্রাইব করেছেন সেগুলো NexaTube-এ চলে আসবে। NexaTube আপনার পাসওয়ার্ড দেখে না। সাইন-ইন শুধু এই ফোনে থাকে, যেকোনো সময় সাইন আউট করতে পারবেন।",
                            "Sign in once with your Gmail / Google account — the channels you subscribe to on YouTube come into NexaTube. NexaTube never sees your password. The sign-in stays only on this phone; sign out any time."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
                            WebView(c).apply {
                                webRef = this
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                // The phone's real mobile browser identity (only the embedded-view marker removed);
                                // never a fake desktop identity, which Google detects and blocks.
                                settings.userAgentString = settings.userAgentString.replace("; wv", "")
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                addJavascriptInterface(object {
                                    @JavascriptInterface fun done(json: String) { webResult.value?.complete(json) }
                                    @JavascriptInterface fun fail(msg: String) { webResult.value?.completeExceptionally(java.io.IOException(msg)) }
                                }, "NexaImport")
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView, url: String) {
                                        val u = runCatching { Uri.parse(url) }.getOrNull()
                                        val host = u?.host.orEmpty()
                                        val path = u?.path.orEmpty()
                                        if (webReading.value) {
                                            when {
                                                host.endsWith("youtube.com") && path.startsWith("/feed/channels") -> view.evaluateJavascript(READ_JS, null)
                                                host.contains("accounts.google.com") -> webResult.value?.completeExceptionally(NotSignedInException())
                                            }
                                            return
                                        }
                                        // Signed in: Google hands back to YouTube (not the /signin hop) with a session.
                                        if (phaseNow.value == Phase.SIGNIN && host.endsWith("youtube.com") && !path.startsWith("/signin") && youtubeCookies() != null) {
                                            scope.launch { delay(1200); read() }
                                        }
                                    }
                                }
                                if (phase == Phase.SIGNIN) loadUrl(START) else loadUrl("about:blank")
                            }
                        })
                        if (phase != Phase.SIGNIN) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                when (phase) {
                                    Phase.READING -> {
                                        CircularProgressIndicator()
                                        Spacer(Modifier.height(18.dp))
                                        Text(if (count > 0) tr("চ্যানেল আনা হচ্ছে… ${num(count)}টি", "Getting your channels… $count") else tr("আপনার সাবস্ক্রিপশন আনা হচ্ছে…", "Getting your subscriptions…"),
                                            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                                    }
                                    Phase.EMPTY -> {
                                        Icon(Icons.Rounded.Subscriptions, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.height(14.dp))
                                        Text(tr("এই অ্যাকাউন্টে কোনো সাবস্ক্রিপশন পাওয়া যায়নি", "No subscriptions found on this account"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                                        Spacer(Modifier.height(6.dp))
                                        Text(tr("অন্য Google অ্যাকাউন্ট ব্যবহার করতে উপরে 'সাইন আউট' চাপুন।", "To use another Google account, tap 'Sign out' above."),
                                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                                        Spacer(Modifier.height(18.dp))
                                        Button(onClick = { close() }) { Text(tr("ঠিক আছে", "OK")) }
                                    }
                                    Phase.ERROR -> {
                                        Icon(Icons.Rounded.CloudOff, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.error)
                                        Spacer(Modifier.height(14.dp))
                                        Text(errorText, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                                        Spacer(Modifier.height(18.dp))
                                        Button(onClick = { read() }) { Text(tr("আবার চেষ্টা করুন", "Try again")) }
                                    }
                                    else -> {}
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
