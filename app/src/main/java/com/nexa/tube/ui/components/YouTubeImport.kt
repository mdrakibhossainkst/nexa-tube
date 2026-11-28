package com.nexa.tube.ui.components

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nexa.tube.NexaApp
import com.nexa.tube.data.ChannelItem
import com.nexa.tube.ui.Nav
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import org.json.JSONArray

/** Opens the in-app "Import from YouTube" sign-in window. */
object YouTubeImport {
    val open = mutableStateOf(false)
    private const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val START = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2Ffeed%2Fchannels"

    /** Scrolls youtube.com/feed/channels until no more channels load, then hands the list to NexaImport.done(). */
    const val SCRAPE_JS = """
(function(){
  if (window.__nexaRunning) return; window.__nexaRunning = true;
  function collect(){
    var out = {}, els = document.querySelectorAll('ytd-channel-renderer');
    els.forEach(function(el){
      var d = el.data || (el.__data && el.__data.data) || {};
      var id = d.channelId || '';
      var name = (d.title && (d.title.simpleText || (d.title.runs && d.title.runs[0].text))) || ((el.querySelector('#text') || {}).textContent || '').trim();
      var th = d.thumbnail && d.thumbnail.thumbnails; var av = th && th.length ? th[th.length-1].url : ((el.querySelector('img') || {}).src || '');
      if (av && av.indexOf('//') === 0) av = 'https:' + av;
      if (!id) { var a = el.querySelector('a[href*="/channel/UC"]'); if (a) { var m = a.href.match(/channel\/(UC[\w-]{22})/); if (m) id = m[1]; } }
      if (id && name) out[id] = {id: id, name: name, avatar: av};
    });
    // also the page's initial data (first batch) in case custom elements are not upgraded yet
    try { JSON.stringify(window.ytInitialData).replace(/"channelRenderer":\{"channelId":"(UC[\w-]{22})"[^]*?"simpleText":"([^"]*)"/g, function(_, id, nm){ if (!out[id]) out[id] = {id: id, name: nm, avatar: ''}; }); } catch(e) {}
    return Object.keys(out).map(function(k){ return out[k]; });
  }
  var last = -1, same = 0;
  function step(){
    window.scrollTo(0, document.documentElement.scrollHeight);
    var n = document.querySelectorAll('ytd-channel-renderer').length;
    NexaImport.progress(n);
    if (n === last) same++; else { same = 0; last = n; }
    if (same >= 4) { NexaImport.done(JSON.stringify(collect())); return; }
    setTimeout(step, 1200);
  }
  setTimeout(step, 1500);
})();
"""

    fun clearWebData(wv: WebView?) {
        runCatching { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() }
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching { wv?.clearCache(true); wv?.clearHistory(); wv?.clearFormData() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    fun Window() {
        if (!open.value) return
        var status by remember { mutableStateOf(tr("YouTube-এ সাইন ইন করুন। আপনার পাসওয়ার্ড বা তথ্য NexaTube কোথাও পাঠায় না — তালিকা নেওয়ার পর সাইন-ইন মুছে ফেলা হয়।",
            "Sign in to YouTube. NexaTube never sends your password or data anywhere — the sign-in is wiped right after the list is read.")) }
        var webRef by remember { mutableStateOf<WebView?>(null) }
        var finished by remember { mutableStateOf(false) }
        fun close() { clearWebData(webRef); webRef?.destroy(); webRef = null; open.value = false }
        Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { close() }) { Icon(Icons.Rounded.Close, tr("বন্ধ", "Close")) }
                        Text(tr("YouTube থেকে আনুন", "Import from YouTube"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    }
                    Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp, vertical = 8.dp))
                    if (!finished) AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
                        clearWebData(null)
                        WebView(c).apply {
                            webRef = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.userAgentString = DESKTOP_UA
                            settings.useWideViewPort = true; settings.loadWithOverviewMode = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            addJavascriptInterface(object {
                                @JavascriptInterface fun progress(n: Int) {
                                    post { status = tr("চ্যানেল পড়া হচ্ছে… ${num(n)}টি", "Reading your channels… $n") }
                                }
                                @JavascriptInterface fun done(json: String) {
                                    post {
                                        val list = runCatching {
                                            val a = JSONArray(json)
                                            (0 until a.length()).map { i -> a.getJSONObject(i) }.map {
                                                ChannelItem(it.getString("id"), it.getString("name"), it.optString("avatar").ifBlank { null })
                                            }
                                        }.getOrDefault(emptyList())
                                        val added = NexaApp.library.importSubscriptions(list)
                                        Nav.toast.value = if (list.isEmpty()) tr("কোনো সাবস্ক্রিপশন পাওয়া যায়নি", "No subscriptions found")
                                            else tr("${num(list.size)}টি চ্যানেল পাওয়া গেছে, নতুন ${num(added)}টি যোগ হলো", "Found ${list.size} channels, added $added new")
                                        finished = true
                                        close()
                                    }
                                }
                            }, "NexaImport")
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, url: String) {
                                    if (url.startsWith("https://www.youtube.com/feed/channels")) {
                                        status = tr("সাইন ইন হয়েছে — চ্যানেলগুলো পড়া হচ্ছে…", "Signed in — reading your channels…")
                                        view.evaluateJavascript(SCRAPE_JS, null)
                                    } else if (url.startsWith("https://www.youtube.com/") && !url.contains("/feed/channels")) {
                                        view.loadUrl("https://www.youtube.com/feed/channels")
                                    }
                                }
                            }
                            loadUrl(START)
                        }
                    })
                }
            }
        }
    }
}
