package com.nexa.tube.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.StreamInfo
import com.nexa.tube.player.StreamPicker
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer

enum class DlState { QUEUED, RUNNING, MUXING, DONE, FAILED, CANCELED, PAUSED }

data class DownloadTask(
    val key: String,
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val audioOnly: Boolean,
    val height: Int,
    val state: DlState = DlState.QUEUED,
    val progress: Float = 0f,
    val bytes: Long = 0,
    val total: Long = 0,
    val uri: String? = null,
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** Current speed in bytes/s (live only, not saved). */
    val speed: Long = 0,
) {
    fun toJson() = JSONObject().apply {
        put("key", key); put("videoId", videoId); put("title", title); put("channel", channel); put("thumbnail", thumbnail)
        put("audioOnly", audioOnly); put("height", height); put("state", state.name); put("progress", progress.toDouble())
        put("bytes", bytes); put("total", total); uri?.let { put("uri", it) }; error?.let { put("error", it) }; put("createdAt", createdAt)
    }
    companion object {
        fun fromJson(o: JSONObject) = DownloadTask(
            o.optString("key"), o.optString("videoId"), o.optString("title"), o.optString("channel"), o.optString("thumbnail"),
            o.optBoolean("audioOnly"), o.optInt("height"),
            runCatching { DlState.valueOf(o.optString("state")) }.getOrDefault(DlState.FAILED).let { if (it == DlState.RUNNING || it == DlState.QUEUED || it == DlState.MUXING) DlState.FAILED else it },
            o.optDouble("progress").toFloat(), o.optLong("bytes"), o.optLong("total"),
            o.optString("uri").takeIf { it.isNotEmpty() }, o.optString("error").takeIf { it.isNotEmpty() }, o.optLong("createdAt"),
        )
    }
}

/**
 * Downloads straight into the phone's shared media collections, so files show up in
 * the Gallery / music apps right away:
 *   video  -> Movies/NexaTube  (MP4: H.264 video + AAC audio, merged on the phone)
 *   audio  -> Music/NexaTube   (MP3 by default, encoded on the phone; or M4A/AAC as-is)
 */
object Downloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var ctx: Context
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()
    private val jobs = HashMap<String, Job>()
    private val index by lazy { File(ctx.filesDir, "downloads.json") }
    private val sem = kotlinx.coroutines.sync.Semaphore(2)

    /** For audio tasks [DownloadTask.height] picks the format. */
    const val AUDIO_MP3 = 0
    const val AUDIO_M4A = 1

    fun init(context: Context) {
        if (::ctx.isInitialized) return
        ctx = context.applicationContext
        _tasks.value = runCatching {
            val a = JSONArray(index.readText()); (0 until a.length()).map { DownloadTask.fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    private fun persist() {
        val snap = _tasks.value
        runCatching { index.writeText(JSONArray().apply { snap.forEach { put(it.toJson()) } }.toString()) }
    }

    private fun upd(key: String, f: (DownloadTask) -> DownloadTask) {
        synchronized(this) { _tasks.value = _tasks.value.map { if (it.key == key) f(it) else it } }
    }

    val activeCount get() = _tasks.value.count { it.state == DlState.RUNNING || it.state == DlState.QUEUED || it.state == DlState.MUXING }

    fun enqueue(videoId: String, title: String, channel: String, thumbnail: String, audioOnly: Boolean, height: Int) {
        val key = "$videoId-${if (audioOnly) "a" else height}-${System.currentTimeMillis()}"
        val t = DownloadTask(key, videoId, title, channel, thumbnail, audioOnly, height)
        synchronized(this) { _tasks.value = listOf(t) + _tasks.value }
        persist()
        DownloadService.start(ctx)
        jobs[key] = scope.launch { sem.acquire(); try { run(t) } finally { sem.release(); jobs.remove(key); persist(); DownloadService.refresh(ctx) } }
        // One "Download started" pop-up per tap; several taps close together are announced together.
        synchronized(startBatch) {
            startBatch.add(key to title.ifBlank { videoId })
            if (startBatch.size == 1) mainHandler.postDelayed({
                val b = synchronized(startBatch) { startBatch.toList().also { startBatch.clear() } }
                DownloadService.announceStarted(ctx, b)
            }, 700)
        }
    }

    private val startBatch = mutableListOf<Pair<String, String>>()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Pop-up notifications allowed? If not, the app shows its own in-app note instead. */
    fun notificationsOn(): Boolean = ::ctx.isInitialized && androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    private val pausing = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Pause keeps the part files; [resume] continues from where it stopped. */
    fun pause(key: String) {
        pausing.add(key)
        jobs.remove(key)?.cancel()
        upd(key) { it.copy(state = DlState.PAUSED, speed = 0) }
        persist()
    }

    fun resume(key: String) {
        val t = _tasks.value.firstOrNull { it.key == key } ?: return
        pausing.remove(key)
        upd(key) { it.copy(state = DlState.QUEUED, error = null) }
        DownloadService.start(ctx)
        jobs[key] = scope.launch { sem.acquire(); try { run(t) } finally { sem.release(); jobs.remove(key); persist() } }
    }

    fun cancel(key: String) {
        jobs.remove(key)?.cancel()
        upd(key) { it.copy(state = DlState.CANCELED) }
        persist(); DownloadService.refresh(ctx)
    }

    fun remove(key: String) {
        jobs.remove(key)?.cancel()
        synchronized(this) { _tasks.value = _tasks.value.filter { it.key != key } }
        persist()
    }

    fun retry(t: DownloadTask) { remove(t.key); enqueue(t.videoId, t.title, t.channel, t.thumbnail, t.audioOnly, t.height) }

    /**
     * Automated check (CI emulator): convert an M4A placed in the app's own external files folder to
     * MP3 with the same code path as "Download as MP3" and publish it to Music/NexaTube.
     */
    fun selfTestMp3(fileName: String) {
        scope.launch {
            val t = DownloadTask("selftest-${System.currentTimeMillis()}", "selftest", "NexaTube MP3 check", "NexaTube", "", true, AUDIO_MP3)
            runCatching {
                val src = File(ctx.getExternalFilesDir(null), fileName)
                val out = File(File(ctx.cacheDir, "dl").apply { mkdirs() }, "selftest.mp3")
                val t0 = System.currentTimeMillis()
                Mp3Encoder.transcode(src, out, t.title, t.channel) {}
                android.util.Log.i("NexaMp3", "MP3 self-test: ${src.length()} B m4a -> ${out.length()} B mp3 in ${System.currentTimeMillis() - t0} ms")
                publish(out, "NexaTube MP3 check.mp3", "audio/mpeg", audio = true, t); out.delete()
            }.onFailure { android.util.Log.e("NexaMp3", "MP3 self-test failed", it) }
        }
    }

    private suspend fun run(t: DownloadTask) {
        upd(t.key) { it.copy(state = DlState.RUNNING, error = null) }
        val tmpDir = File(ctx.cacheDir, "dl").apply { mkdirs() }
        val parts = mutableListOf<File>()
        try {
            // If one client's stream URLs are refused (HTTP 403), start over with the next client.
            var client = 0
            while (true) {
                try {
                    val info = InnerTube.player(t.videoId, client)
                    val safe = t.title.replace(Regex("""[\\/:*?"<>|\n\r\t]"""), " ").replace(Regex("\\s+"), " ").trim().take(90).ifEmpty { t.videoId }
                    if (t.audioOnly) {
                        val a = StreamPicker.bestM4a(info) ?: StreamPicker.bestAudio(info) ?: error("No audio stream")
                        val f = File(tmpDir, "${t.key}.m4a"); parts += f
                        val asM4a = t.height == AUDIO_M4A
                        fetch(info, a.url, a.contentLength, f, t.key, 0f, if (asM4a) 1f else 0.6f)
                        val uri = if (asM4a) publish(f, "$safe.m4a", "audio/mp4", audio = true, t) else {
                            // Real MP3: decode on the phone and encode with the bundled LAME (jump3r) encoder.
                            upd(t.key) { it.copy(state = DlState.MUXING) }
                            val mp3 = File(tmpDir, "${t.key}.mp3"); parts += mp3
                            Mp3Encoder.transcode(f, mp3, t.title, t.channel) { p -> upd(t.key) { it.copy(progress = 0.6f + 0.4f * p) } }
                            publish(mp3, "$safe.mp3", "audio/mpeg", audio = true, t)
                        }
                        upd(t.key) { it.copy(state = DlState.DONE, progress = 1f, uri = uri.toString()) }
                    } else {
                        val v = StreamPicker.bestVideo(info, t.height, mp4Only = true)
                        val a = StreamPicker.bestM4a(info)
                        val out = File(tmpDir, "${t.key}.mp4"); parts += out
                        val m0 = StreamPicker.muxed(info)
                        if (v == null || a == null || (v.height <= 360 && m0 != null)) {
                            val m = m0 ?: error("No video stream")
                            fetch(info, m.url, m.contentLength, out, t.key, 0f, 1f)
                        } else {
                            val vf = File(tmpDir, "${t.key}.v.mp4"); val af = File(tmpDir, "${t.key}.a.m4a"); parts += vf; parts += af
                            val total = (v.contentLength + a.contentLength).coerceAtLeast(1)
                            val vShare = v.contentLength.toFloat() / total
                            fetch(info, v.url, v.contentLength, vf, t.key, 0f, vShare)
                            fetch(info, a.url, a.contentLength, af, t.key, vShare, 1f)
                            upd(t.key) { it.copy(state = DlState.MUXING) }
                            mux(vf, af, out)
                        }
                        val uri = publish(out, "$safe.mp4", "video/mp4", audio = false, t)
                        upd(t.key) { it.copy(state = DlState.DONE, progress = 1f, uri = uri.toString()) }
                    }
                    break
                } catch (e: java.io.IOException) {
                    if (e.message?.contains("HTTP 403") == true && client + 1 < InnerTube.playerClientCount) {
                        parts.forEach { it.delete() }; parts.clear()
                        client++
                    } else throw e
                }
            }
        } catch (e: CancellationException) {
            if (t.key in pausing) { upd(t.key) { it.copy(state = DlState.PAUSED, speed = 0) }; return }
            upd(t.key) { it.copy(state = DlState.CANCELED, speed = 0) }
        } catch (e: Exception) {
            upd(t.key) { it.copy(state = DlState.FAILED, speed = 0, error = friendlyError(e)) }
        } finally {
            if (t.key !in pausing) parts.forEach { it.delete() }
        }
    }

    private fun friendlyError(e: Exception): String {
        val m = e.message ?: e.javaClass.simpleName
        return when {
            e is java.net.UnknownHostException || e is java.net.SocketTimeoutException || e is java.net.ConnectException ->
                com.nexa.tube.util.tr("ইন্টারনেট সংযোগ নেই — Retry চাপুন, যেখানে থেমেছিল সেখান থেকে চলবে", "No internet connection — tap Retry to continue where it stopped")
            m.contains("HTTP 403") -> com.nexa.tube.util.tr("YouTube ফাইলটি দিল না (403) — Retry চাপুন", "YouTube refused the file (403) — tap Retry")
            else -> m
        }
    }

    /** Downloads in 8 MB ranges (stable speed) with retries; continues an existing part file (pause / network drop). */
    private suspend fun fetch(info: StreamInfo, url: String, length: Long, out: File, key: String, from: Float, to: Float) {
        val chunk = 8L * 1024 * 1024
        val existing = if (out.exists()) out.length() else 0L
        if (length > 0 && existing >= length) { upd(key) { it.copy(progress = to, bytes = length, total = length) }; return }
        var lastT = System.currentTimeMillis(); var lastB = existing; var speed = 0L
        java.io.FileOutputStream(out, existing > 0).buffered().use { os ->
            var pos = existing
            val buf = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val end = if (length > 0) minOf(pos + chunk, length) - 1 else pos + chunk - 1
                var attempt = 0
                var got = 0L
                while (true) {
                    try {
                        got = 0
                        val req = Request.Builder().url(url).header("User-Agent", info.userAgent).header("Range", "bytes=$pos-$end").build()
                        InnerTube.http.newCall(req).execute().use { r ->
                            if (r.code == 416) return
                            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                            val body = r.body ?: throw java.io.IOException("empty")
                            body.byteStream().use { ins ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = ins.read(buf); if (n < 0) break
                                    os.write(buf, 0, n); got += n
                                    val done = pos + got
                                    if ((got and 0x3FFFFL) < n) {
                                        val now = System.currentTimeMillis()
                                        if (now - lastT >= 700) { speed = (done - lastB) * 1000 / (now - lastT); lastT = now; lastB = done }
                                        val sp = speed
                                        if (length > 0) upd(key) { it.copy(progress = from + (to - from) * (done.toFloat() / length), bytes = done, total = length, speed = sp) }
                                        else upd(key) { it.copy(bytes = done, speed = sp) }
                                    }
                                }
                            }
                        }
                        break
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        // keep what was already written (resume inside the chunk) and wait out short network drops (~2 min)
                        pos += got; got = 0; os.flush()
                        if (e.message?.contains("HTTP 403") == true || ++attempt >= 12) throw e
                        upd(key) { it.copy(speed = 0) }
                        delay(minOf(2000L * attempt, 15_000L))
                        continue
                    }
                }
                pos += got
                if (got == 0L || (length > 0 && pos >= length)) break
                if (length <= 0 && got < chunk) break
            }
        }
    }

    /** Merge H.264 video track + AAC audio track into one MP4 on the phone (no FFmpeg). */
    private fun mux(video: File, audio: File, out: File) {
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val ve = MediaExtractor().apply { setDataSource(video.absolutePath) }
        val ae = MediaExtractor().apply { setDataSource(audio.absolutePath) }
        try {
            fun track(e: MediaExtractor, prefix: String): Int {
                for (i in 0 until e.trackCount) if (e.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME)?.startsWith(prefix) == true) return i
                error("track $prefix missing")
            }
            val vi = track(ve, "video/"); val ai = track(ae, "audio/")
            ve.selectTrack(vi); ae.selectTrack(ai)
            val vOut = muxer.addTrack(ve.getTrackFormat(vi)); val aOut = muxer.addTrack(ae.getTrackFormat(ai))
            muxer.start()
            val buf = ByteBuffer.allocate(4 * 1024 * 1024)
            val bi = MediaCodec.BufferInfo()
            // Interleave by timestamp so the file plays smoothly everywhere.
            var vDone = false; var aDone = false
            while (!vDone || !aDone) {
                val useVideo = !vDone && (aDone || ve.sampleTime <= ae.sampleTime)
                val ex = if (useVideo) ve else ae
                bi.offset = 0
                bi.size = ex.readSampleData(buf, 0)
                if (bi.size < 0) { if (useVideo) vDone = true else aDone = true; continue }
                bi.presentationTimeUs = ex.sampleTime
                bi.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(if (useVideo) vOut else aOut, buf, bi)
                ex.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer.release() }; ve.release(); ae.release()
        }
    }

    private fun publish(src: File, name: String, mime: String, audio: Boolean, t: DownloadTask): Uri {
        val resolver = ctx.contentResolver
        if (Build.VERSION.SDK_INT >= 29) {
            val coll = if (audio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                       else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, (if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) + "/NexaTube")
                put(MediaStore.MediaColumns.TITLE, t.title)
                if (audio) put(MediaStore.Audio.Media.ARTIST, t.channel)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(coll, values) ?: error("MediaStore insert failed")
            try {
                resolver.openOutputStream(uri)!!.use { os -> src.inputStream().use { it.copyTo(os) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
            return uri
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES), "NexaTube").apply { mkdirs() }
            var dest = File(dir, name); var n = 1
            while (dest.exists()) { dest = File(dir, name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.')); n++ }
            src.copyTo(dest)
            MediaScannerConnection.scanFile(ctx, arrayOf(dest.absolutePath), arrayOf(mime), null)
            return Uri.fromFile(dest)
        }
    }
}
