package com.nexa.tube.stats

import android.content.Context
import android.os.Build
import com.nexa.tube.BuildConfig
import com.nexa.tube.NexaApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.LocalDate

/**
 * Anonymous usage count (how many installs, which countries) for the
 * developer's dashboard. Sends at most once a day: a random install id,
 * app version, Android version and app language. No name, no account, no
 * watch history, no IP stored by the app. Can be turned off in Settings.
 */
object UsageStats {
    const val ENDPOINT = "https://nexatube-stats.nexa-tg-drive.workers.dev/stats/ping"

    fun pingIfDue(context: Context) {
        val store = NexaApp.settings
        val s = store.value
        if (!s.usageStats || BuildConfig.DEBUG) return
        val today = LocalDate.now().toString()
        if (store.lastPingDay == today) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                val body = JSONObject().apply {
                    put("install_id", s.installId)
                    put("os", "android")
                    put("app_version", BuildConfig.VERSION_NAME)
                    put("version_code", BuildConfig.VERSION_CODE)
                    put("android_version", Build.VERSION.RELEASE ?: "")
                    put("sdk_int", Build.VERSION.SDK_INT)
                    put("lang", if (s.language == "bn") "bn" else "en")
                    put("emulator", NexaApp.isEmulator)
                }
                val req = Request.Builder().url(ENDPOINT)
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .header("User-Agent", "NexaTube/${BuildConfig.VERSION_NAME}")
                    .build()
                com.nexa.tube.data.InnerTube.http.newCall(req).execute().use { r ->
                    if (r.isSuccessful) store.lastPingDay = today
                }
            }
        }
    }
}
