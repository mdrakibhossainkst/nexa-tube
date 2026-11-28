package com.nexa.tube

import android.app.Application
import android.os.Build
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.Library
import com.nexa.tube.data.Recommender
import com.nexa.tube.data.SettingsStore
import com.nexa.tube.download.Downloads
import com.nexa.tube.stats.UsageStats

class NexaApp : Application(), coil.ImageLoaderFactory {
    /** Images: no crossfade, RGB_565 where possible, 20 % memory cache + 200 MB disk cache. */
    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this)
        .crossfade(false).allowRgb565(true).respectCacheHeaders(false)
        .memoryCache { coil.memory.MemoryCache.Builder(this).maxSizePercent(0.20).build() }
        .diskCache { coil.disk.DiskCache.Builder().directory(cacheDir.resolve("img")).maxSizeBytes(200L * 1024 * 1024).build() }
        .build()

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.nexa.tube.util.Net.init(this)
        settings = SettingsStore(this)
        library = Library(this)
        recommender = Recommender(library, settings)
        val s = settings.value
        InnerTube.hl = if (s.language == "bn") "bn" else "en"
        InnerTube.gl = s.region
        Downloads.init(this)
        UsageStats.pingIfDue(this)
    }

    companion object {
        lateinit var instance: NexaApp
            private set
        lateinit var settings: SettingsStore
            private set
        lateinit var library: Library
            private set
        lateinit var recommender: Recommender
            private set

        val isEmulator: Boolean
            get() = Build.FINGERPRINT.startsWith("generic") || Build.FINGERPRINT.contains("emulator") ||
                Build.MODEL.contains("Emulator") || Build.MODEL.contains("Android SDK built for") ||
                Build.HARDWARE.contains("goldfish") || Build.HARDWARE.contains("ranchu") || Build.PRODUCT.contains("sdk")
    }
}
