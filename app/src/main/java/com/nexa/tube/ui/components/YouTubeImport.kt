package com.nexa.tube.ui.components

import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.nexa.tube.NexaApp
import com.nexa.tube.data.ChannelItem
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.NotSignedInException
import com.nexa.tube.data.YouTubeAccount
import com.nexa.tube.ui.Nav
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import kotlinx.coroutines.*
import org.json.JSONObject

/**
 * Google sign-in for the YouTube account + "Import from YouTube" (the channels you subscribe to
 * on YouTube come into NexaTube). Nothing else: no files, no Google Takeout.
 *
 *  - Sign-in runs on Google's own page inside NexaTube. The session stays on this phone (like a
 *    browser stays signed in), so the next import - and the automatic re-sync every 12 hours -
 *    needs no new sign-in.
 *  - 1.0.7: several accounts ([YouTubeAccount]): "Add account" signs in one more account, the
 *    avatar menu in Library switches between them or signs the active one out.
 *  - 3.0.4 (owner order): the desktop sign-in system on the phone too. Sign-in is Google's own
 *    page inside NexaTube with a REMEMBERED profile: "Sign in" continues straight through with
 *    the account Google remembers here (passive), "Add account" opens Google's account chooser
 *    (one tap on a remembered account). The accounts.google.com session is never wiped — not on
 *    a rejected-browser retry, not on sign-out — so once signed in, the account stays remembered
 *    and switching saved accounts is one tap with no password. Android's device-account picker
 *    stays only as a secondary choice (a saved account switches instantly; a never-signed-in
 *    device account still meets Google's page, where Google itself may ask the password the
 *    first time — Android never hands a third-party app the phone's YouTube session).
 *  - 1.0.7: the page gets a consistent browser identity (Chrome for Android user agent + matching
 *    client hints, no "embedded app" X-Requested-With header where WebView allows removing it).
 *    If Google still refuses the browser ("This browser or app may not be secure"), NexaTube tries
 *    the phone's plain WebView identity once, then explains what to update.
 *  - The list is read two ways: (1) directly from YouTube with the session cookies and the same
 *    SAPISIDHASH authorisation youtube.com uses; (2) if YouTube refuses that, from inside the
 *    signed-in page itself (youtube.com/feed/channels) exactly as the page loads it.
 */
object YouTubeImport {
    private const val TAG = "NexaSignIn"
    val open = mutableStateOf(false)
    /** 1.0.7: the window signs in ONE MORE account (no subscription import afterwards). */
    val addMode = mutableStateOf(false)
    /** True while this phone holds a YouTube session from an earlier sign-in. */
    val signedIn = mutableStateOf(false)
    /** 1.0.5: changes on every sign-in / sign-out / account switch, so account feeds (Home, YouTube history, comments) reload. */
    val session = mutableIntStateOf(0)
    /** Next update: device Google account picked in Android's account picker (e-mail pre-filled on Google's page). */
    val loginHint = mutableStateOf<String?>(null)
    /** Next update: bumped to open Android's device-account picker; [pickAdd] = it adds one more account. */
    val pickRequest = mutableIntStateOf(0)
    var pickAdd = false
    /** Next update: profile-picture account switch list (top bar / Library), like YouTube. */
    val switchOpen = mutableStateOf(false)

    /** CI emulator check only (intent extras): load this page in the configured sign-in WebView instead of Google. */
    val testUrl = mutableStateOf<String?>(null)
    /** CI emulator check only: force one browser identity. */
    val testIdent = mutableStateOf<Ident?>(null)
    /** CI emulator check only: log what the page sees (user agent, client hints, Google's email field). */
    val testDiag = mutableStateOf(false)

    enum class Ident { CHROME, WEBVIEW }

    const val START = "https://accounts.google.com/ServiceLogin?service=youtube&passive=false&continue=" +
        "https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26next%3Dhttps%253A%252F%252Fm.youtube.com%252F"

    /** Google's page for one device account: its e-mail is already filled in, nothing to type. */
    fun startUrl(hint: String?): String =
        if (hint.isNullOrBlank()) START else START + "&login_hint=" + java.net.URLEncoder.encode(hint, "UTF-8")

    /**
     * Adding an account by typing: Google's own account chooser first — accounts already signed
     * in inside NexaTube continue with one tap, "Use another account" types a new one.
     */
    // Owner order: mail + password sign-in everywhere, like before.
    const val CHOOSER = START
    private const val FEED = "https://m.youtube.com/feed/channels"
    private const val PREFS = "nexa_youtube_import"
    private const val AUTO_SYNC_MS = 12 * 60 * 60 * 1000L

    /**
     * The ONE way into Google sign-in (desktop system). Signed in already → the import
     * window (Library tab, as before). Signed out → Google's page inside NexaTube:
     * an account Google remembers here continues by itself, no picker, no password.
     */
    fun openSignIn() {
        if (signedIn.value) {
            Nav.go(com.nexa.tube.ui.Screen.Library)
            loginHint.value = null
            addMode.value = false
            open.value = true
        } else beginSignIn(add = false, hint = null)
    }

    /** Avatar menu / switch list › Add account: Google's account chooser (desktop "add"). */
    fun addAccount() = beginSignIn(add = true, hint = null)

    /** Opens Android's own picker with this phone's Google accounts (handled in [Host]).
     *  Secondary choice only: a saved account switches instantly, a new one meets
     *  Google's page with its e-mail filled in. */
    fun pickDeviceAccount(add: Boolean) {
        pickAdd = add
        pickRequest.intValue++
    }

    /** Same desktop flow (kept for existing callers): continue, or chooser when adding. */
    fun signInManually(add: Boolean) = beginSignIn(add = add, hint = null)

    /**
     * Opens the sign-in window AFTER the old youtube.com cookies are gone (the
     * accounts.google.com remembered session stays). Clearing first, page second:
     * clearing while Google's page loads could wipe the fresh session it just set,
     * which sent the user back to sign in again.
     */
    fun beginSignIn(add: Boolean, hint: String?) {
        loginHint.value = hint
        addMode.value = add
        var opened = false
        fun show() { if (!opened) { opened = true; open.value = true } }
        YouTubeAccount.clearYouTubeCookies { show() }
        // Never leave the tap dead if a cookie callback is lost.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ show() }, 1500)
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The ACTIVE account's youtube.com session (Cookie header), or null when signed out. Main thread. */
    fun youtubeCookies(): String? = YouTubeAccount.activeCookie()

    /** Called once at start. */
    fun init(c: Context) {
        YouTubeAccount.load(c)
        // 1.0.6 and older kept one session only in the WebView cookie store: adopt it as the first account.
        if (YouTubeAccount.accounts.value.isEmpty() && prefs(c).getBoolean("signed_in", false)) {
            YouTubeAccount.liveCookie()?.let { YouTubeAccount.addSignedIn(it, null) }
        }
        val active = YouTubeAccount.active
        signedIn.value = active != null
        if (active != null) {
            // the WebView store must hold the active account (it is what the in-page import reads)
            if (YouTubeAccount.sapisid(YouTubeAccount.liveCookie()) != YouTubeAccount.sapisid(active.cookie)) YouTubeAccount.switchTo(active.key)
            refreshProfiles()
        }
    }

    /** Fills in name / @handle / picture of saved accounts that do not have them yet. */
    fun refreshProfiles(force: Boolean = false) {
        val todo = YouTubeAccount.accounts.value.filter { force || it.name == null || it.photo == null || it.email == null }
        if (todo.isEmpty()) return
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            for (a in todo) {
                // Retry with growing pauses: one refused answer at app start
                // used to leave the profile as just "Google" for the session.
                var p: com.nexa.tube.data.AccountProfile? = null
                for (wait in listOf(0L, 3000L, 10000L, 30000L)) {
                    if (wait > 0) delay(wait)
                    p = runCatching { InnerTube.accountProfile(a.cookie) }
                        .onFailure { Log.w(TAG, "account profile failed: ${it.javaClass.simpleName}") }.getOrNull()
                    if (p != null) break
                }
                if (p != null) YouTubeAccount.setProfile(a.key, p)
            }
        }
    }

    private fun markSignedIn(c: Context) {
        signedIn.value = YouTubeAccount.active != null
        session.intValue++
        com.nexa.tube.ui.screens.YtHistoryCache.clear()
        runCatching { android.webkit.CookieManager.getInstance().flush() }
        prefs(c).edit().putBoolean("signed_in", true).putLong("last_sync", System.currentTimeMillis()).apply()
    }

    /** 1.0.7: signs the ACTIVE account out. Another saved account (if any) becomes active. */
    fun signOut(c: Context) {
        val a = YouTubeAccount.active
        // Sign-out removes the saved account only; Google's remembered session
        // stays (desktop profile behaviour), so signing back in is one tap.
        val next = if (a != null) YouTubeAccount.remove(a.key) else { YouTubeAccount.clearYouTubeCookies(); null }
        if (next == null) prefs(c).edit().clear().apply()
        signedIn.value = next != null
        session.intValue++
        com.nexa.tube.ui.screens.YtHistoryCache.clear()
    }

    /** 1.0.7: avatar menu › Switch account. */
    fun switchTo(key: String) {
        if (key == YouTubeAccount.active?.key) return
        YouTubeAccount.switchTo(key)
        signedIn.value = true
        session.intValue++
        com.nexa.tube.ui.screens.YtHistoryCache.clear()
    }

    /** Silent re-sync (new subscriptions only) when the app opens, at most every 12 hours. */
    fun autoSync(c: Context) {
        val p = prefs(c)
        if (!signedIn.value || System.currentTimeMillis() - p.getLong("last_sync", 0) < AUTO_SYNC_MS) return
        val cookie = youtubeCookies() ?: return
        p.edit().putLong("last_sync", System.currentTimeMillis()).apply()
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            runCatching { InnerTube.signedInSubscriptions(cookie) }.onSuccess { l -> if (l.isNotEmpty()) NexaApp.library.importSubscriptions(l) }
        }
    }

    // ------------------------------------------------------------------ browser identity
    private val CHROME_VER = Regex("Chrome/(\\d+)(\\.[\\d.]+)?")

    /** Chrome for Android's own (reduced) user agent, same Chrome version as this phone's WebView engine. */
    fun chromeUa(def: String): String {
        val major = CHROME_VER.find(def)?.groupValues?.get(1) ?: "131"
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
    }

    private fun chromeMetadata(def: String): UserAgentMetadata {
        val m = CHROME_VER.find(def)
        val major = m?.groupValues?.get(1) ?: "131"
        val full = major + (m?.groupValues?.get(2)?.takeIf { it.isNotEmpty() } ?: ".0.0.0")
        fun brand(b: String, v: String, f: String) = UserAgentMetadata.BrandVersion.Builder().setBrand(b).setMajorVersion(v).setFullVersion(f).build()
        return UserAgentMetadata.Builder()
            .setBrandVersionList(listOf(brand("Google Chrome", major, full), brand("Chromium", major, full), brand("Not_A Brand", "24", "24.0.0.0")))
            .setFullVersion(full)
            .setPlatform("Android").setPlatformVersion(Build.VERSION.RELEASE ?: "")
            .setModel(Build.MODEL ?: "").setMobile(true).setArchitecture("")
            .build()
    }

    private fun canDropRequestedWith() = runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST) }.getOrDefault(false)

    /** Order in which the identities are tried. Chrome first only where WebView lets us drop the embedded-app header. */
    fun identOrder(): List<Ident> {
        testIdent.value?.let { f -> return listOf(f) + Ident.entries.filter { it != f } }
        return if (canDropRequestedWith()) listOf(Ident.CHROME, Ident.WEBVIEW) else listOf(Ident.WEBVIEW, Ident.CHROME)
    }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    private fun configure(wv: WebView, ident: Ident) {
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setSupportMultipleWindows(false)
        val def = runCatching { WebSettings.getDefaultUserAgent(wv.context) }.getOrDefault(s.userAgentString)
        if (ident == Ident.CHROME) {
            s.userAgentString = chromeUa(def)
            if (runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA) }.getOrDefault(false))
                runCatching { WebSettingsCompat.setUserAgentMetadata(s, chromeMetadata(def)) }
            if (canDropRequestedWith()) runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet()) }
        } else {
            s.userAgentString = null   // the phone's own WebView identity, untouched
        }
        android.webkit.CookieManager.getInstance().setAcceptCookie(true)
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        Log.i(TAG, "webview=${runCatching { WebViewCompat.getCurrentWebViewPackage(wv.context)?.versionName }.getOrNull()} ident=$ident " +
            "dropXRW=${canDropRequestedWith()} uaMeta=${runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA) }.getOrDefault(false)} ua=${s.userAgentString}")
    }

    /** Google's "Couldn't sign you in — This browser or app may not be secure" page. */
    fun isRejectedUrl(u: Uri?): Boolean = u != null && (u.host ?: "").endsWith("accounts.google.com") && (u.path ?: "").contains("/signin/rejected")

    private fun openStore(ctx: Context, pkg: String) {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(market) }.onFailure {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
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

    /** English wording of Google's refusal page (the URL check above covers every language). */
    private const val REJECT_JS = "(function(){var t=(document.body&&document.body.innerText)||'';return /may not be secure/i.test(t)})()"
    /** CI check only: what the page sees (user agent, client-hint brands, Google's email field) + the header echo body. */
    private const val DIAG_JS = "(function(){try{return JSON.stringify({ua:navigator.userAgent,brands:(navigator.userAgentData?navigator.userAgentData.brands:null)," +
        "emailField:!!document.querySelector('input[type=email]'),title:document.title,body:(location.host.indexOf('google')<0&&document.body?document.body.innerText.slice(0,1500):'')})}catch(e){return String(e)}})()"

    /**
     * Always composed (MainActivity): Android's device-account picker + the profile switch list
     * + the sign-in window. The picker is Android's own screen with the Google accounts already
     * on this phone — NexaTube only receives the e-mail the user picks, never a password.
     */
    @Composable
    fun Host() {
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val email = if (r.resultCode == Activity.RESULT_OK)
                r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.takeIf { it.isNotBlank() } else null
            when {
                email == null -> Unit // user backed out of the picker: stay as we are
                else -> {
                    val saved = YouTubeAccount.findByEmail(email)
                    if (saved != null) {
                        // Signed in here before: switch at once, no sign-in page (like YouTube).
                        switchTo(saved.key)
                        signedIn.value = true
                        Nav.toast(tr("${saved.label} অ্যাকাউন্টে বদলানো হয়েছে", "Switched to ${saved.label}"))
                    } else {
                        beginSignIn(add = pickAdd, hint = email)
                    }
                }
            }
        }
        LaunchedEffect(pickRequest.intValue) {
            if (pickRequest.intValue == 0) return@LaunchedEffect
            val intent = AccountManager.newChooseAccountIntent(
                null, null, arrayOf("com.google"), true,
                tr("এই ফোনের Google অ্যাকাউন্ট দিয়ে চালিয়ে যান", "Continue with a Google account on this phone"),
                null, null, null)
            runCatching { picker.launch(intent) }.onFailure {
                Log.w(TAG, "device account picker unavailable: ${it.javaClass.simpleName}")
                signInManually(pickAdd) // e.g. a TV with no account picker: Google's page as before
            }
        }
        SwitchDialog()
        Window()
    }

    /** Profile picture › Switch account: saved accounts, then add a device account / another account. */
    @Composable
    private fun SwitchDialog() {
        if (!switchOpen.value) return
        val cs = MaterialTheme.colorScheme
        val accounts = YouTubeAccount.accounts.value
        val active = YouTubeAccount.active
        LaunchedEffect(Unit) { refreshProfiles() }
        AlertDialog(
            onDismissRequest = { switchOpen.value = false },
            title = { Text(tr("অ্যাকাউন্ট বদলান", "Switch account")) },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    accounts.forEach { a ->
                        val isActive = a.key == active?.key
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                            switchOpen.value = false
                            if (!isActive) { switchTo(a.key); Nav.toast(tr("${a.label} অ্যাকাউন্টে বদলানো হয়েছে", "Switched to ${a.label}")) }
                        }.padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(a.photo, a.label, 40.dp)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(a.label, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                a.email?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                a.handle?.takeIf { it != a.email }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                            if (isActive) Icon(Icons.Rounded.CheckCircle, tr("চালু", "Active"), tint = cs.primary)
                        }
                    }
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { switchOpen.value = false; addAccount() }
                        .padding(vertical = 10.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.PersonAdd, null, tint = cs.primary) }
                        Text(tr("আরেকটি অ্যাকাউন্ট যোগ করুন", "Add another account"), style = MaterialTheme.typography.bodyLarge, color = cs.primary, modifier = Modifier.padding(horizontal = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { switchOpen.value = false }) { Text(tr("বন্ধ", "Close")) } },
        )
    }

    private enum class Phase { SIGNIN, READING, EMPTY, ERROR, REJECTED }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    @Composable
    fun Window() {
        if (!open.value) return
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val adding = remember { addMode.value }
        val hint = remember { loginHint.value }
        // Device account picked → Google's page with that e-mail filled in; adding by typing →
        // Google's account chooser (accounts signed in here continue with one tap).
        val signInUrl = if (hint != null) startUrl(hint) else if (adding) CHOOSER else START
        val order = remember { identOrder() }
        var ident by remember { mutableStateOf(order.first()) }
        val tried = remember { mutableStateListOf(order.first()) }
        var webKey by remember { mutableIntStateOf(0) }
        var retrying by remember { mutableStateOf(false) }
        var phase by remember {
            mutableStateOf(if (!adding && testUrl.value == null && signedIn.value) Phase.READING else Phase.SIGNIN)
        }
        var count by remember { mutableIntStateOf(0) }
        var errorText by remember { mutableStateOf("") }
        var webRef by remember { mutableStateOf<WebView?>(null) }
        var job by remember { mutableStateOf<Job?>(null) }
        var capturing by remember { mutableStateOf(false) }
        var completed by remember { mutableStateOf(false) }
        // Web-route plumbing: the page load and the in-page script both report here.
        val webResult = remember { mutableStateOf<CompletableDeferred<String>?>(null) }
        val webReading = remember { mutableStateOf(false) }
        val phaseNow = rememberUpdatedState(phase)
        val diag = testDiag.value || testUrl.value != null || testIdent.value != null

        // A fresh sign-in must not capture the previous account's youtube.com session, but the
        // accounts.google.com session stays (remembered profile): an account signed in here
        // before then continues without a password. beginSignIn cleared the youtube.com
        // cookies BEFORE this window opened — clearing here would race Google's page load
        // and could wipe the fresh session, sending the user back to sign in again.

        fun close() {
            job?.cancel(); webRef?.stopLoading(); webRef = null
            // an unfinished sign-in (add account / retry) may have emptied the cookie store: put the active account back
            val a = YouTubeAccount.active
            if (!completed && a != null && YouTubeAccount.sapisid(YouTubeAccount.liveCookie()) != YouTubeAccount.sapisid(a.cookie)) YouTubeAccount.switchTo(a.key)
            open.value = false; addMode.value = false; loginHint.value = null; testUrl.value = null; testIdent.value = null; testDiag.value = false
        }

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
            // Session expired: drop the dead youtube.com cookies first, then load
            // Google's page — the remembered Google session continues it with no
            // password (clearing after the load could wipe the fresh session).
            phase = Phase.SIGNIN
            capturing = false
            val wv = webRef
            YouTubeAccount.clearYouTubeCookies { wv?.loadUrl(signInUrl) }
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
                    notSignedIn -> startSignIn()
                    else -> {
                        errorText = tr("এই মুহূর্তে চ্যানেলের তালিকা আনা গেল না। ইন্টারনেট সংযোগ দেখে আবার চেষ্টা করুন।",
                            "Couldn't get your channel list right now. Check the internet connection and try again.")
                        phase = Phase.ERROR
                    }
                }
            }
        }

        /** Google handed back to YouTube with a session: save the account (with its name + picture), then go on. */
        fun captured() {
            if (capturing || phaseNow.value != Phase.SIGNIN) return
            val live = YouTubeAccount.liveCookie() ?: return
            capturing = true
            Log.i(TAG, "signed in (session found), ident=$ident")
            phase = Phase.READING
            job?.cancel()
            job = scope.launch {
                delay(800)
                val cookie = YouTubeAccount.liveCookie() ?: live
                val profile = runCatching { InnerTube.accountProfile(cookie) }
                    .onFailure { Log.w(TAG, "account profile failed: ${it.javaClass.simpleName}") }.getOrNull()
                val a = YouTubeAccount.addSignedIn(cookie, profile, hint)
                completed = true
                markSignedIn(ctx)
                if (profile == null) refreshProfiles()
                if (adding) {
                    Nav.toast(tr("${a.label} হিসেবে সাইন ইন হয়েছে", "Signed in as ${a.label}"))
                    close()
                } else {
                    job = null
                    read()
                }
            }
        }

        fun rejected() {
            if (phaseNow.value != Phase.SIGNIN) return
            Log.i(TAG, "Google refused this browser (ident=$ident)")
            val next = order.firstOrNull { it !in tried }
            if (next != null) {
                tried += next
                retrying = true
                // Never wipe the whole cookie store here: that forgot the remembered
                // Google session and forced a password next time. Only the dead
                // youtube.com cookies go, then a new WebView with the other identity.
                YouTubeAccount.clearYouTubeCookies { ident = next }
            } else {
                phase = Phase.REJECTED
            }
        }

        fun tryAgain() {
            tried.clear(); tried += order.first()
            retrying = false
            capturing = false
            phase = Phase.SIGNIN
            // Keep the remembered Google session (see rejected()); clear only
            // youtube.com cookies, then reopen Google's page.
            YouTubeAccount.clearYouTubeCookies { ident = order.first(); webKey++ }
        }

        fun checkUrl(url: String?) {
            val u = runCatching { Uri.parse(url) }.getOrNull() ?: return
            val host = u.host.orEmpty(); val path = u.path.orEmpty()
            if (webReading.value) return
            if (isRejectedUrl(u)) { rejected(); return }
            // Signed in: Google hands back to YouTube (not the /signin hop) with a session.
            if (phaseNow.value == Phase.SIGNIN && testUrl.value == null && host.endsWith("youtube.com") && !path.startsWith("/signin") && YouTubeAccount.liveCookie() != null) {
                captured()
            }
        }

        LaunchedEffect(Unit) { if (phase == Phase.READING) read() }
        // Safety net: some sign-in endings change the page without a "page finished" event.
        LaunchedEffect(phase, ident, webKey) {
            while (phase == Phase.SIGNIN) {
                delay(2500)
                checkUrl(webRef?.url)
            }
        }

        // 1.0.7: drawn inside the app's own window (a full-screen layer, not a separate dialog window): it covers the
        // whole screen down to the bottom edge, and the keyboard pushes Google's email / password box and "Next" up
        // above it (imePadding) instead of covering them.
        androidx.activity.compose.BackHandler { close() }
        Box(Modifier.fillMaxSize()) {
            Surface(Modifier.fillMaxSize().semantics { contentDescription = "Google sign-in window" }, color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { close() }) { Icon(Icons.Rounded.Close, tr("বন্ধ", "Close")) }
                        Text(if (adding) tr("আরেকটি অ্যাকাউন্ট যোগ করুন", "Add another account") else if (signedIn.value) tr("YouTube থেকে আনুন", "Import from YouTube") else tr("Google দিয়ে সাইন ইন", "Sign in with Google"),
                            style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(6.dp))
                    }
                    if (phase == Phase.SIGNIN) Text(
                        if (retrying) tr("Google এই পদ্ধতিটি নেয়নি — অন্যভাবে আবার চেষ্টা করা হচ্ছে, আবার সাইন ইন করুন।",
                            "Google didn't accept that — trying again another way. Please sign in again.")
                        else if (hint != null) tr("এই ফোনের $hint অ্যাকাউন্ট দিয়েই চালিয়ে যাচ্ছেন — ইমেইল লিখতে হবে না। প্রথমবার Google পাসওয়ার্ড চাইতে পারে; এরপর এই অ্যাকাউন্ট NexaTube-এ নিজে থেকেই সাইন ইন থাকবে। NexaTube আপনার পাসওয়ার্ড দেখে না।",
                            "Continuing with $hint, the account on this phone — no e-mail to type. The first time, Google may ask for the password and to tap the number shown on your phone; after that this account stays signed in to NexaTube by itself and switching takes one tap. NexaTube never sees your password.")
                        else tr("আপনার Gmail / Google অ্যাকাউন্ট দিয়ে সাইন ইন করুন — YouTube-এর সাবস্ক্রিপশন, ইতিহাস ও সুপারিশ NexaTube-এ চলে আসবে, আর কমেন্ট করতে পারবেন। NexaTube আপনার পাসওয়ার্ড দেখে না। সাইন-ইন শুধু এই ফোনে থাকে।",
                            "Sign in with your Gmail / Google account — your YouTube subscriptions, history and recommendations come into NexaTube, and you can comment. NexaTube never sees your password. The sign-in stays only on this phone."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        key(ident, webKey) {
                            AndroidView(modifier = Modifier.fillMaxSize().semantics { contentDescription = "Google sign-in page" }, factory = { c ->
                                WebView(c).apply {
                                    webRef = this
                                    configure(this, ident)
                                    addJavascriptInterface(object {
                                        @JavascriptInterface fun done(json: String) { webResult.value?.complete(json) }
                                        @JavascriptInterface fun fail(msg: String) { webResult.value?.completeExceptionally(java.io.IOException(msg)) }
                                    }, "NexaImport")
                                    webViewClient = object : WebViewClient() {
                                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                            if (diag) runCatching { Uri.parse(url) }.getOrNull()?.let { Log.i(TAG, "nav ${it.host}${it.path}") }
                                            checkUrl(url)
                                        }
                                        override fun onPageFinished(view: WebView, url: String) {
                                            val u = runCatching { Uri.parse(url) }.getOrNull()
                                            val host = u?.host.orEmpty()
                                            val path = u?.path.orEmpty()
                                            Log.i(TAG, "page $host$path")
                                            if (diag) {
                                                view.evaluateJavascript(DIAG_JS) { r -> Log.i(TAG, "diag $host$path $r") }
                                                // Google draws its form a moment after the page finishes loading
                                                view.postDelayed({ runCatching { view.evaluateJavascript(DIAG_JS) { r -> Log.i(TAG, "diag+4s $host$path $r") } } }, 4000)
                                            }
                                            if (webReading.value) {
                                                when {
                                                    host.endsWith("youtube.com") && path.startsWith("/feed/channels") -> view.evaluateJavascript(READ_JS, null)
                                                    host.contains("accounts.google.com") -> webResult.value?.completeExceptionally(NotSignedInException())
                                                }
                                                return
                                            }
                                            if (host.endsWith("accounts.google.com") && phaseNow.value == Phase.SIGNIN) {
                                                view.evaluateJavascript(REJECT_JS) { r -> if (r == "true") rejected() }
                                            }
                                            checkUrl(url)
                                        }
                                    }
                                    val t = testUrl.value
                                    when {
                                        t != null -> loadUrl(t)
                                        phase == Phase.SIGNIN -> loadUrl(signInUrl)
                                        else -> loadUrl("about:blank")
                                    }
                                }
                            }, onRelease = { runCatching { it.stopLoading(); it.destroy() } })
                        }
                        if (phase != Phase.SIGNIN) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                when (phase) {
                                    Phase.READING -> {
                                        CircularProgressIndicator()
                                        Spacer(Modifier.height(18.dp))
                                        Text(when {
                                            !completed && capturing -> tr("সাইন ইন হচ্ছে…", "Signing in…")
                                            count > 0 -> tr("চ্যানেল আনা হচ্ছে… ${num(count)}টি", "Getting your channels… $count")
                                            else -> tr("আপনার সাবস্ক্রিপশন আনা হচ্ছে…", "Getting your subscriptions…")
                                        }, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                                    }
                                    Phase.EMPTY -> {
                                        Icon(Icons.Rounded.Subscriptions, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.height(14.dp))
                                        Text(tr("এই অ্যাকাউন্টে কোনো সাবস্ক্রিপশন পাওয়া যায়নি", "No subscriptions found on this account"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                                        Spacer(Modifier.height(6.dp))
                                        Text(tr("অন্য Google অ্যাকাউন্ট ব্যবহার করতে লাইব্রেরি › YouTube অ্যাকাউন্টে নিজের ছবিতে চাপ দিয়ে 'অ্যাকাউন্ট যোগ করুন' বা 'অ্যাকাউন্ট বদলান' বেছে নিন।",
                                            "To use another Google account, tap your picture in Library › YouTube account and choose 'Add account' or 'Switch account'."),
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
                                    Phase.REJECTED -> {
                                        Icon(Icons.Rounded.Security, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.error)
                                        Spacer(Modifier.height(14.dp))
                                        Text(tr("Google এই ফোনের ব্রাউজার অংশটিকে নিরাপদ মনে করছে না", "Google says this phone's browser part may not be secure"),
                                            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                                        Spacer(Modifier.height(8.dp))
                                        Text(tr("Play Store থেকে \"Android System WebView\" আর \"Chrome\" আপডেট করুন, তারপর 'আবার চেষ্টা করুন' চাপুন।",
                                            "Update \"Android System WebView\" and \"Chrome\" from the Play Store, then tap 'Try again'."),
                                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                                        Spacer(Modifier.height(18.dp))
                                        Button(onClick = { tryAgain() }, modifier = Modifier.fillMaxWidth()) { Text(tr("আবার চেষ্টা করুন", "Try again")) }
                                        Spacer(Modifier.height(8.dp))
                                        OutlinedButton(onClick = { openStore(ctx, "com.google.android.webview") }, modifier = Modifier.fillMaxWidth()) { Text(tr("WebView আপডেট করুন", "Update WebView")) }
                                        Spacer(Modifier.height(8.dp))
                                        OutlinedButton(onClick = { openStore(ctx, "com.android.chrome") }, modifier = Modifier.fillMaxWidth()) { Text(tr("Chrome আপডেট করুন", "Update Chrome")) }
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
