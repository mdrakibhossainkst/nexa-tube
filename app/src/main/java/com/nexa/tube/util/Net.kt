package com.nexa.tube.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * 1.0.4 — fixes the false "No internet" the owner saw when opening the app.
 *
 * Cause: right after the app opens (or comes back after the phone slept), Android's network
 * is often not ready for a second — DNS / Private DNS is still validating, or the connection
 * the app kept from earlier is dead. The very first YouTube request then failed at once
 * (UnknownHost / connect / "unexpected end of stream") and the screen showed the Wi-Fi-off
 * error with the raw message, although the internet was fine a moment later.
 *
 * Fix: every request is retried a few times on such network errors (dead connections are
 * dropped first, and it waits up to a few seconds for Android to report a working network);
 * the error screens retry by themselves as soon as the network is back; and the message says
 * "no internet" only when the phone really has no working connection.
 */
object Net {
    private val _online = MutableStateFlow(true)
    /** true while Android reports a network with internet (validated where the phone supports it). */
    val online: StateFlow<Boolean> = _online
    private var cm: ConnectivityManager? = null

    fun init(context: Context) {
        val c = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        cm = c
        _online.value = check()
        runCatching {
            c.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { _online.value = true }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    _online.value = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }
                override fun onLost(network: Network) { _online.value = check() }
            })
        }
    }

    /** Has the phone a network with internet right now? (Unknown → true, so we never block wrongly.) */
    fun check(): Boolean {
        val c = cm ?: return true
        return runCatching {
            val n = c.activeNetwork ?: return false
            val caps = c.getNetworkCapabilities(n) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    /** 1.0.6: a network Android has VALIDATED (really reaches the internet). Unknown → true. */
    fun validated(): Boolean {
        val c = cm ?: return true
        return runCatching {
            val n = c.activeNetwork ?: return false
            val caps = c.getNetworkCapabilities(n) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrDefault(true)
    }

    fun isNetworkError(e: Throwable?): Boolean {
        var t = e
        while (t != null) {
            if (t is java.net.UnknownHostException || t is java.net.ConnectException || t is java.net.SocketTimeoutException ||
                t is java.net.NoRouteToHostException || t is javax.net.ssl.SSLException || t is java.net.SocketException ||
                t is okhttp3.internal.http2.StreamResetException ||
                (t is IOException && listOf("unexpected end of stream", "connection reset", "connection closed", "connection abort", "broken pipe").any { t.message?.contains(it, true) == true })) return true
            t = t.cause
        }
        return false
    }

    /** Text for an error screen. Says "no internet" only when the phone really is offline. */
    fun message(e: Throwable): String = when {
        isNetworkError(e) && !check() -> tr("ইন্টারনেট সংযোগ নেই। সংযোগ ফিরলে নিজে থেকেই আবার লোড হবে।", "No internet connection. It will load again by itself when you're back online.")
        isNetworkError(e) -> tr("YouTube-এ পৌঁছানো যায়নি — আবার চেষ্টা করুন।", "Couldn't reach YouTube — please try again.")
        else -> e.message ?: "Error"
    }

    /** Waits (blocking, on a network thread) up to [ms] for a working network. */
    private fun waitOnline(ms: Long) {
        val end = SystemClock.elapsedRealtime() + ms
        while (!check() && SystemClock.elapsedRealtime() < end) Thread.sleep(250)
    }

    /** OkHttp interceptor: retries a request up to 3 times on network errors (not on HTTP errors). */
    class RetryInterceptor(private val evict: () -> Unit) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            var last: IOException? = null
            for (attempt in 0 until 3) {
                if (chain.call().isCanceled()) break
                try {
                    return chain.proceed(chain.request())
                } catch (e: IOException) {
                    if (!isNetworkError(e) || chain.call().isCanceled()) throw e
                    last = e
                    evict()                       // drop connections that died while the app/phone slept
                    waitOnline(6_000)             // network still coming up after start / wake
                    Thread.sleep(600L * (attempt + 1))
                }
            }
            throw last ?: IOException("Canceled")
        }
    }
}
