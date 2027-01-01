package com.nexa.tube.data

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import androidx.compose.runtime.mutableStateOf
import com.nexa.tube.ui.components.YouTubeImport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 1.0.7: name, @handle and picture of a signed-in YouTube account (youtube.com avatar menu). */
data class AccountProfile(val name: String, val handle: String?, val photo: String?, val email: String? = null)

/**
 * 1.0.7: one Google / YouTube account signed in on this phone. [cookie] is the youtube.com session
 * (Cookie header) that the sign-in left behind; kept only in app-private storage, never sent
 * anywhere except youtube.com.
 */
data class SavedAccount(
    val key: String,
    val cookie: String,
    val name: String? = null,
    val handle: String? = null,
    val photo: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    /** Google account e-mail (from the account menu / the device account picked): lets a device
     *  account that was signed in here once switch back instantly, with no sign-in page. */
    val email: String? = null,
) {
    val label: String get() = name?.takeIf { it.isNotBlank() } ?: handle?.takeIf { it.isNotBlank() } ?: email?.substringBefore("@")?.takeIf { it.isNotBlank() } ?: "Google"
}

/**
 * 1.0.5 — the YouTube account (same Google sign-in as "Import from YouTube") used for
 * personalised Home recommendations, the YouTube watch history and comments.
 *
 * 1.0.7 — several accounts (like YouTube's "Switch account"). Each sign-in is saved with its own
 * session; the ACTIVE one is what every account request uses. The WebView cookie store always
 * holds the active account's session (so the in-page subscription import also reads that account).
 */
object YouTubeAccount {
    private const val TAG = "NexaTube"
    private const val PREFS = "nexa_youtube_accounts"

    val accounts = mutableStateOf<List<SavedAccount>>(emptyList())
    val activeKey = mutableStateOf<String?>(null)
    private var appCtx: Context? = null

    val active: SavedAccount? get() = accounts.value.firstOrNull { it.key == activeKey.value } ?: accounts.value.firstOrNull()

    /** True while this phone holds a YouTube session. */
    val signedIn: Boolean get() = runCatching { YouTubeImport.signedIn.value }.getOrDefault(false)

    /** Signed in AND the user allows account use (Settings toggle, not in kids mode). */
    fun enabled(s: Settings): Boolean = s.useYouTubeAccount && !s.kidsMode && signedIn

    /** The ACTIVE account's session cookie, or null when signed out. Read on the main thread (WebView cookie store). */
    suspend fun cookie(): String? {
        if (!signedIn) return null
        return runCatching { withContext(Dispatchers.Main.immediate) { YouTubeImport.youtubeCookies() } }.getOrNull()
    }

    /** The session cookie only when [enabled]; else null. */
    suspend fun cookieIfEnabled(s: Settings): String? = if (enabled(s)) cookie() else null

    fun log(what: String, e: Throwable?) {
        Log.w(TAG, "YouTube account $what failed, using the on-device feed" + (e?.let { ": ${it.javaClass.simpleName}: ${it.message}" } ?: ": empty response"))
    }

    // ------------------------------------------------------------------ store
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(c: Context) {
        appCtx = c.applicationContext
        val p = prefs(c)
        val arr = runCatching { JSONArray(p.getString("accounts", "[]")) }.getOrDefault(JSONArray())
        val list = ArrayList<SavedAccount>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val cookie = o.optString("cookie").takeIf { sapisid(it) != null } ?: continue
            list += SavedAccount(o.optString("key").ifEmpty { keyFor(cookie) }, cookie, o.optString("name").ifEmpty { null },
                o.optString("handle").ifEmpty { null }, o.optString("photo").ifEmpty { null }, o.optLong("addedAt", System.currentTimeMillis()),
                o.optString("email").ifEmpty { null })
        }
        accounts.value = list
        activeKey.value = p.getString("active", null)?.takeIf { k -> list.any { it.key == k } } ?: list.firstOrNull()?.key
    }

    private fun save() {
        val c = appCtx ?: return
        val arr = JSONArray()
        accounts.value.forEach { a ->
            arr.put(JSONObject().put("key", a.key).put("cookie", a.cookie).put("name", a.name ?: "").put("handle", a.handle ?: "")
                .put("photo", a.photo ?: "").put("addedAt", a.addedAt).put("email", a.email ?: ""))
        }
        prefs(c).edit().putString("accounts", arr.toString()).putString("active", activeKey.value).apply()
    }

    fun sapisid(cookie: String?): String? = cookie?.split(';')?.map { it.trim() }?.firstNotNullOfOrNull { kv ->
        val i = kv.indexOf('=')
        if (i > 0 && (kv.substring(0, i) == "SAPISID" || kv.substring(0, i) == "__Secure-3PAPISID")) kv.substring(i + 1).takeIf { it.isNotEmpty() } else null
    }

    private fun keyFor(cookie: String): String {
        val s = sapisid(cookie) ?: cookie
        return "sid-" + java.security.MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }

    /** The live youtube.com cookies of the WebView store (null when it holds no signed-in session). */
    fun liveCookie(): String? = runCatching {
        val cm = CookieManager.getInstance()
        listOf("https://www.youtube.com", "https://m.youtube.com", "https://youtube.com")
            .mapNotNull { cm.getCookie(it) }.firstOrNull { sapisid(it) != null }
    }.getOrNull()

    /**
     * Session of the active account. The WebView store normally holds it (Google refreshes some
     * cookies over time, so the live copy wins and is saved back); otherwise the saved copy is used.
     */
    fun activeCookie(): String? {
        val a = active ?: return null
        val live = liveCookie()
        if (live != null && sapisid(live) == sapisid(a.cookie)) {
            if (live != a.cookie) replace(a.copy(cookie = live))
            return live
        }
        return a.cookie
    }

    private fun replace(a: SavedAccount) {
        accounts.value = accounts.value.map { if (it.key == a.key) a else it }
        save()
    }

    private fun sameAccount(a: SavedAccount, p: AccountProfile?, key: String): Boolean = when {
        a.key == key -> true
        p == null -> false
        p.email != null && a.email != null -> p.email.equals(a.email, ignoreCase = true)
        p.handle != null && a.handle != null -> p.handle.equals(a.handle, ignoreCase = true)
        else -> a.name != null && a.name == p.name && a.photo == p.photo
    }

    /** The saved account for a device Google account e-mail, if it was signed in here before. */
    fun findByEmail(email: String?): SavedAccount? =
        email?.takeIf { it.isNotBlank() }?.let { e -> accounts.value.firstOrNull { it.email.equals(e, ignoreCase = true) } }

    /** A fresh sign-in: saved (or an earlier copy of the same account refreshed) and made active. */
    fun addSignedIn(cookie: String, profile: AccountProfile?, emailHint: String? = null): SavedAccount {
        val key = keyFor(cookie)
        val old = accounts.value.firstOrNull { sameAccount(it, profile, key) } ?: findByEmail(profile?.email ?: emailHint)
        val a = SavedAccount(old?.key ?: key, cookie, profile?.name ?: old?.name, profile?.handle ?: old?.handle,
            profile?.photo ?: old?.photo, old?.addedAt ?: System.currentTimeMillis(), profile?.email ?: old?.email ?: emailHint)
        accounts.value = if (old != null) accounts.value.map { if (it.key == old.key) a else it } else accounts.value + a
        activeKey.value = a.key
        save()
        return a
    }

    fun setProfile(key: String, p: AccountProfile) {
        val a = accounts.value.firstOrNull { it.key == key } ?: return
        // the same Google account saved twice (signed in again before its name was known): keep one
        val dup = accounts.value.firstOrNull { it.key != key && sameAccount(it, p, "") }
        var list = accounts.value.map { if (it.key == key) a.copy(name = p.name, handle = p.handle, photo = p.photo ?: a.photo, email = p.email ?: a.email) else it }
        if (dup != null) list = list.filter { it.key != dup.key }
        accounts.value = list
        save()
    }

    /** Makes [key] active and puts its session into the WebView cookie store. */
    fun switchTo(key: String) {
        val a = accounts.value.firstOrNull { it.key == key } ?: return
        activeKey.value = key
        save()
        writeCookieStore(a.cookie)
    }

    /** Removes [key]; returns the account that is active afterwards (null = signed out). */
    fun remove(key: String): SavedAccount? {
        accounts.value = accounts.value.filter { it.key != key }
        if (activeKey.value == key) activeKey.value = accounts.value.firstOrNull()?.key
        save()
        val now = active
        // Last account out: youtube.com cookies go, but the accounts.google.com
        // remembered session stays, so the next sign-in continues with one tap
        // (desktop remembered-profile behaviour) instead of a password again.
        if (now != null) writeCookieStore(now.cookie) else clearYouTubeCookies()
        return now
    }

    // NOTE: there is deliberately no "clear all cookies" here. Wiping the whole
    // store forgot Google's remembered session and forced a password on the next
    // sign-in; only youtube.com cookies are ever cleared (below).

    /**
     * Expires only the youtube.com cookies, keeping the accounts.google.com session: like a
     * browser, Google then remembers the accounts signed in here, so continuing with one of
     * them (or adding it again) needs no password. [onDone] runs after the last expiry.
     */
    fun clearYouTubeCookies(onDone: (() -> Unit)? = null) {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull()
        if (cm == null) { onDone?.invoke(); return }
        val names = LinkedHashSet<String>()
        for (host in listOf("https://www.youtube.com", "https://m.youtube.com", "https://music.youtube.com", "https://youtube.com")) {
            runCatching { cm.getCookie(host) }.getOrNull()?.split(';')?.forEach { kv ->
                val t = kv.trim(); val i = t.indexOf('=')
                if (i > 0) names += t.substring(0, i)
            }
        }
        if (names.isEmpty()) { onDone?.invoke(); return }
        var left = names.size
        val done = { if (--left <= 0) { runCatching { cm.flush() }; onDone?.invoke() } }
        for (name in names) {
            val attrs = if (name.startsWith("__Host-")) "; Path=/; Secure" else "; Domain=.youtube.com; Path=/; Secure"
            runCatching {
                cm.setCookie("https://www.youtube.com", "$name=; Expires=Thu, 01 Jan 1970 00:00:00 GMT$attrs") { done() }
            }.onFailure { done() }
        }
    }

    /** Replaces the WebView's youtube.com session with one account's (Google session kept). */
    private fun writeCookieStore(cookie: String) {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
        clearYouTubeCookies {
            for (kv in cookie.split(';')) {
                val t = kv.trim(); val i = t.indexOf('=')
                if (i <= 0) continue
                val name = t.substring(0, i)
                // __Host- cookies must not carry a Domain; the others are shared by www./m./music.youtube.com
                val attrs = if (name.startsWith("__Host-")) "; Path=/; Secure" else "; Domain=.youtube.com; Path=/; Secure"
                runCatching { cm.setCookie("https://www.youtube.com", t + attrs) }
            }
            runCatching { cm.flush() }
        }
    }
}
