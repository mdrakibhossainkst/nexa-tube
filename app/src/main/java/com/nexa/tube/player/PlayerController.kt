package com.nexa.tube.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.nexa.tube.NexaApp
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NowPlaying(
    val item: VideoItem,
    val info: StreamInfo? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val audioOnly: Boolean = false,
    val height: Int = 0,
    /** null = automatic quality (adapts to the connection, up to the Wi-Fi / mobile-data limit); else the fixed height the user picked. */
    val manualHeight: Int? = null,
    /** Dubbed-audio language id the user picked; null = the video's ORIGINAL language (always the default). */
    val audioTrackId: String? = null,
    /** True when this video plays through our adaptive DASH manifest (small segments, auto quality). */
    val adaptive: Boolean = false,
    val dislikes: Dislikes? = null,
    val deArrowTitle: String? = null,
    val captions: List<LyricLine> = emptyList(),
    val captionLang: String? = null,
    val lyrics: Lyrics? = null,
)

/**
 * Single player for the whole app. The ExoPlayer instance lives here and is
 * exposed to the system (notification, lock screen, headset, Bluetooth) by
 * [PlaybackService]'s MediaSession, so playback continues in the background.
 */
@OptIn(UnstableApi::class)
object PlayerController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var appCtx: Context
    lateinit var player: ExoPlayer
        private set
    var audioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
        private set

    private val _now = MutableStateFlow<NowPlaying?>(null)
    val now: StateFlow<NowPlaying?> = _now.asStateFlow()
    private val _queue = MutableStateFlow<List<VideoItem>>(emptyList())
    val queue: StateFlow<List<VideoItem>> = _queue.asStateFlow()
    private val _index = MutableStateFlow(0)
    val index: StateFlow<Int> = _index.asStateFlow()
    private val _kidsLimitHit = MutableStateFlow(false)
    val kidsLimitHit: StateFlow<Boolean> = _kidsLimitHit.asStateFlow()

    private var loadJob: Job? = null
    private var tickJob: Job? = null
    private var equalizer: Equalizer? = null
    private var bass: BassBoost? = null
    private var sleepJob: Job? = null
    private val _sleepAt = MutableStateFlow<Long?>(null)
    val sleepAt: StateFlow<Long?> = _sleepAt.asStateFlow()

    fun init(context: Context) {
        if (::player.isInitialized) return
        appCtx = context.applicationContext
        audioSessionId = Util.generateAudioSessionIdV21(appCtx)
        // Decoder fallback (1.0.4): if the phone's first video decoder can't start, use the next one
        // instead of failing (some phones list a hardware decoder that refuses certain streams).
        val renderers = androidx.media3.exoplayer.DefaultRenderersFactory(appCtx).setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(appCtx, renderers)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            // Bigger, steadier buffer than the default: start after ~1 s of data, keep up to 2 min ahead.
            .setLoadControl(
                androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(30_000, 120_000, 1_000, 2_500)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build()
            )
            .build()
        player.audioSessionId = audioSessionId
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) onEnded()
            }
            override fun onPlayerError(error: PlaybackException) {
                android.util.Log.w("NexaPlay", "player error ${error.errorCodeName}: ${error.cause?.message}")
                val cur = _now.value ?: return
                // Video decoder failed (black picture / stop): rebuild the stream at the same spot once,
                // and at most 720p if the phone said the video is beyond what it can decode.
                if (error.errorCode in PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED &&
                    cur.info != null && !cur.audioOnly && decoderRetries < 2) {
                    decoderRetries++
                    val lower = if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES && cur.height > 720) 720 else cur.manualHeight
                    android.util.Log.w("NexaPlay", "decoder recovery ${error.errorCodeName} -> rebuild h=$lower")
                    rebuild(cur.copy(error = null, loading = false), false, lower, cur.audioTrackId)
                    player.playWhenReady = true
                    return
                }
                // Stream URLs expire after some hours: refresh once and continue from the same spot.
                // If YouTube refuses one client's URLs mid-stream (HTTP 403), the next client is tried.
                if (error.errorCode in listOf(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) &&
                    cur.info != null && streamRetries < InnerTube.playerClientCount) {
                    streamRetries++
                    val pos = player.currentPosition
                    load(cur.item, startMs = pos, forceAudio = cur.audioOnly, forceHeight = cur.manualHeight, client = streamRetries - 1, isRetry = true)
                } else {
                    _now.value = cur.copy(loading = false, error = error.errorCodeName)
                }
            }
        })
        applyEqualizer(NexaApp.settings.value)
        startTicker()
    }

    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaController>? = null

    /**
     * Starts [PlaybackService] and connects to its MediaSession. Media3 only shows the media
     * notification (thumbnail, title, previous / play-pause / next, lock-screen card) and keeps
     * the service in the foreground while a controller is connected — without this connection
     * playback stopped when the app was left or the phone locked.
     */
    private fun ensureService() {
        runCatching { appCtx.startService(Intent(appCtx, PlaybackService::class.java)) }
        if (controllerFuture == null) runCatching {
            val token = androidx.media3.session.SessionToken(appCtx, ComponentName(appCtx, PlaybackService::class.java))
            controllerFuture = androidx.media3.session.MediaController.Builder(appCtx, token).buildAsync()
        }
    }

    private fun releaseController() {
        controllerFuture?.let { androidx.media3.session.MediaController.releaseFuture(it) }
        controllerFuture = null
    }

    // ------------------------------------------------------------------ queue
    fun playList(items: List<VideoItem>, start: Int = 0, audio: Boolean? = null) {
        if (items.isEmpty()) return
        if (!kidsAllowed()) return
        _queue.value = items.distinctBy { it.id }
        _index.value = start.coerceIn(0, _queue.value.lastIndex)
        load(_queue.value[_index.value], forceAudio = audio)
    }

    fun play(item: VideoItem, audio: Boolean? = null) {
        if (!kidsAllowed()) return
        val q = _queue.value
        val existing = q.indexOfFirst { it.id == item.id }
        if (existing >= 0) { _index.value = existing } else { _queue.value = listOf(item); _index.value = 0 }
        load(item, forceAudio = audio)
        if (existing < 0) scope.launch { fillQueue(item) }
    }

    fun addNext(item: VideoItem) {
        val q = _queue.value.toMutableList()
        if (q.isEmpty()) { play(item); return }
        q.removeAll { it.id == item.id }
        q.add((_index.value + 1).coerceAtMost(q.size), item)
        _queue.value = q
        _index.value = q.indexOfFirst { it.id == _now.value?.item?.id }.coerceAtLeast(0)
    }

    fun addToQueue(item: VideoItem) {
        if (_queue.value.isEmpty()) { play(item); return }
        if (_queue.value.none { it.id == item.id }) _queue.value = _queue.value + item
    }

    fun removeFromQueue(pos: Int) {
        val q = _queue.value.toMutableList()
        if (pos !in q.indices || pos == _index.value) return
        q.removeAt(pos)
        if (pos < _index.value) _index.value -= 1
        _queue.value = q
    }

    fun moveInQueue(from: Int, to: Int) {
        val q = _queue.value.toMutableList()
        if (from !in q.indices || to !in q.indices) return
        val curId = q[_index.value].id
        q.add(to, q.removeAt(from))
        _queue.value = q
        _index.value = q.indexOfFirst { it.id == curId }
    }

    fun playAt(pos: Int) {
        val q = _queue.value
        if (pos !in q.indices) return
        _index.value = pos
        load(q[pos])
    }

    fun hasNext() = _index.value < _queue.value.lastIndex
    fun next() {
        if (hasNext()) playAt(_index.value + 1)
        else _now.value?.let { cur -> scope.launch { fillQueue(cur.item); if (hasNext()) playAt(_index.value + 1) } }
    }
    fun previous() {
        if (player.currentPosition > 5000 || _index.value == 0) player.seekTo(0) else playAt(_index.value - 1)
    }

    /** Auto-fills the queue: radio for music, related videos for normal videos. */
    private suspend fun fillQueue(seed: VideoItem) {
        val more = runCatching {
            if (seed.isMusic) InnerTube.musicQueue(seed.id) else InnerTube.next(seed.id).related.filter { !it.isShort && !it.isLive }
        }.getOrDefault(emptyList())
        val hidden = NexaApp.library.state.value.hiddenIds
        val existing = _queue.value.map { it.id }.toSet()
        _queue.value = _queue.value + more.filter { it.id !in existing && it.id !in hidden }.take(25)
    }

    private fun onEnded() {
        val s = NexaApp.settings.value
        _now.value?.let { NexaApp.library.savePosition(it.item.id, 0) }
        if (s.autoplayNext || (_now.value?.item?.isMusic == true)) next()
    }

    // ------------------------------------------------------------------- load
    fun reloadCurrent(audio: Boolean? = null, height: Int? = null) {
        val cur = _now.value ?: return
        // Already loaded and healthy: switch audio-only / video from the same response (instant, same spot).
        if (cur.info != null && cur.error == null && !cur.loading) { rebuild(cur, audio ?: cur.audioOnly, height ?: cur.manualHeight, cur.audioTrackId); return }
        load(cur.item, startMs = player.currentPosition, forceAudio = audio ?: cur.audioOnly, forceHeight = height ?: cur.manualHeight)
    }

    private var streamRetries = 0
    private var decoderRetries = 0

    /** Set by MainActivity: true while the app's screen is visible (started), incl. picture-in-picture. */
    @Volatile var uiVisible = false

    // Black-screen watchdog (1.0.4, item 12): while a video plays on screen, the number of frames
    // really drawn must keep growing. If the time runs on (sound plays) but no new frame is drawn
    // for 4 s, the picture is stuck/black: first hand the surface over again and seek to the same
    // spot (decoder restarts from a key frame); if it happens again soon, rebuild the stream.
    private var wdFrames = -1
    private var wdFrameAt = 0L
    private var wdPosAt = 0L
    private var wdLastFix = 0L
    private var wdFixes = 0
    private var wdItem: String? = null

    private fun watchReset(nowMs: Long) { wdFrames = -1; wdFrameAt = nowMs; wdPosAt = player.currentPosition }

    private fun renderedFrames(): Int {
        val c = player.videoDecoderCounters ?: return -1
        c.ensureUpdated()
        return c.renderedOutputBufferCount
    }

    private fun blackScreenWatchdog(cur: NowPlaying, nowMs: Long) {
        if (wdItem != cur.item.id) { wdItem = cur.item.id; wdFixes = 0; watchReset(nowMs) }
        val expected = uiVisible && !cur.audioOnly && !cur.loading && cur.error == null && player.isPlaying &&
            player.videoFormat != null && VideoSurfaces.ownerOnScreen()
        if (!expected) { watchReset(nowMs); return }
        val frames = renderedFrames()
        val pos = player.currentPosition
        if (frames < 0) { watchReset(nowMs); return }
        if (frames != wdFrames) { wdFrames = frames; wdFrameAt = nowMs; wdPosAt = pos; return }
        if (nowMs - wdFrameAt < 4_000 || pos - wdPosAt < 3_500 || wdFixes >= 4) return
        wdFixes++
        val again = nowMs - wdLastFix < 20_000
        wdLastFix = nowMs
        android.util.Log.w("NexaPlay", "black-screen watchdog: no new frame for ${nowMs - wdFrameAt} ms (pos +${pos - wdPosAt} ms) -> ${if (again) "rebuild" else "rebind+seek"}")
        if (again) rebuild(cur, false, cur.manualHeight, cur.audioTrackId)
        else { VideoSurfaces.rebind(); player.seekTo(pos) }
        watchReset(nowMs)
    }

    private fun load(item0: VideoItem, startMs: Long = -1, forceAudio: Boolean? = null, forceHeight: Int? = null, client: Int = 0, isRetry: Boolean = false) {
        // Shared links carry only the id: use YouTube's standard thumbnail so the mini player / notification never show an empty box.
        val item = if (item0.thumbnail.isBlank()) item0.copy(thumbnail = "https://i.ytimg.com/vi/${item0.id}/hqdefault.jpg") else item0
        if (!isRetry) { streamRetries = 0; decoderRetries = 0 }
        loadJob?.cancel()
        ensureService()
        val s = NexaApp.settings.value
        val audio = forceAudio ?: (s.audioOnly || item.isMusic)
        val keepManual = if (isRetry) _now.value?.manualHeight else null
        val keepTrack = if (isRetry) _now.value?.audioTrackId else null
        _now.value = NowPlaying(item = item, audioOnly = audio)
        player.stop()
        loadJob = scope.launch {
            try {
                val info = withContext(Dispatchers.IO) { InnerTube.player(item.id, client) }
                val full = item.copy(
                    title = item.title.ifEmpty { info.title },
                    channel = item.channel.ifEmpty { info.author },
                    channelId = item.channelId ?: info.channelId,
                    durationSec = if (item.durationSec > 0) item.durationSec else info.lengthSec,
                )
                val manual = forceHeight ?: keepManual
                val height = StreamPicker.targetHeight(appCtx, s, manual)
                val built = buildSource(info, audio, height, full, keepTrack, manual)
                android.util.Log.i("NexaPlay", "load ${item.id} client=$client formats=${info.formats.size} adaptive=${built.adaptive} h=${built.height} audio=$audio")
                applyTrackLimits(built.adaptive, height, manual)
                player.setMediaSource(built.source)
                player.playbackParameters = PlaybackParameters(s.defaultSpeed)
                player.prepare()
                val resume = if (startMs >= 0) startMs else if (s.resumePlayback && !full.isMusic) NexaApp.library.positionOf(item.id) else 0
                if (resume > 5000 && (info.lengthSec == 0 || resume < info.lengthSec * 1000L - 10_000)) player.seekTo(resume)
                player.playWhenReady = true
                _now.value = NowPlaying(item = full, info = info, loading = false, audioOnly = audio, height = built.height,
                    manualHeight = manual, audioTrackId = keepTrack, adaptive = built.adaptive)
                NexaApp.library.addHistory(full)
                loadExtras(full, info)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("NexaPlay", "load ${item.id} client=$client failed: ${e.javaClass.simpleName}: ${e.message}")
                _now.value = NowPlaying(item = item, loading = false, error = com.nexa.tube.util.Net.message(e), audioOnly = audio)
                // A shared link carries only the id: still show the real title / channel even when playback failed.
                if (item.title.isBlank()) {
                    val ex = runCatching { InnerTube.next(item.id) }.getOrNull()
                    if (ex?.title != null && _now.value?.item?.id == item.id) {
                        val named = item.copy(title = ex.title, channel = ex.channelName ?: item.channel, channelId = ex.channelId ?: item.channelId,
                            thumbnail = item.thumbnail.ifEmpty { "https://i.ytimg.com/vi/${item.id}/hqdefault.jpg" })
                        _now.value = _now.value?.copy(item = named)
                    }
                }
            }
        }
    }

    private fun httpFactory(info: StreamInfo) = DefaultHttpDataSource.Factory()
        .setUserAgent(info.userAgent)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(20_000)

    private class Built(val source: MediaSource, val height: Int, val adaptive: Boolean)

    private fun buildSource(info: StreamInfo, audio: Boolean, height: Int, item: VideoItem, trackId: String?, manual: Int?): Built {
        val meta = MediaMetadata.Builder()
            .setTitle(item.title).setArtist(item.channel).setDisplayTitle(item.title)
            .setArtworkUri(Uri.parse(item.thumbnail.ifEmpty { info.thumbnail }))
            .build()
        val f = httpFactory(info)
        fun mi(url: String) = MediaItem.Builder().setUri(url).setMediaId(info.id).setMediaMetadata(meta).build()
        if (info.isLive && info.hlsUrl != null) {
            return Built(HlsMediaSource.Factory(f).createMediaSource(mi(info.hlsUrl)), 0, true)
        }
        // The iOS client's direct URLs stop after ~1 MB without an iOS attestation token,
        // but its HLS manifest plays through, so prefer HLS whenever that client gave one.
        if (info.userAgent == InnerTube.IOS_UA && info.hlsUrl != null) {
            return Built(HlsMediaSource.Factory(f).createMediaSource(mi(info.hlsUrl)), 0, true)
        }
        val lowData = NexaApp.settings.value.let { it.dataSaver && it.dataSaverQuality <= 360 } && StreamPicker.isMetered(appCtx)
        // 1) Adaptive DASH: small segments + automatic quality (fixes the buffering).
        runCatching { Dash.build(info, audio, height, trackId, lowData && audio) }.getOrNull()?.let { manifest ->
            val src = androidx.media3.exoplayer.dash.DashMediaSource.Factory(f)
                .createMediaSource(manifest, MediaItem.Builder().setUri("https://www.youtube.com/watch?v=" + info.id)
                    .setMediaId(info.id).setMimeType(androidx.media3.common.MimeTypes.APPLICATION_MPD).setMediaMetadata(meta).build())
            return Built(src, if (audio) 0 else (manual ?: height), true)
        }
        // 2) Fallback: progressive streams read in 10 MB range chunks.
        val prog = ProgressiveMediaSource.Factory(ChunkedDataSource.Factory(f))
        val a = StreamPicker.bestAudio(info, lowData && audio, trackId)
        if (audio && a != null) return Built(prog.createMediaSource(mi(a.url)), 0, false)
        val v = StreamPicker.bestVideo(info, height)
        if (v != null && a != null && v.height > 360) {
            return Built(MergingMediaSource(true, prog.createMediaSource(mi(v.url)), prog.createMediaSource(mi(a.url))), v.height, false)
        }
        val m = StreamPicker.muxed(info)
        if (m != null) return Built(prog.createMediaSource(mi(m.url)), m.height, false)
        if (v != null && a != null) return Built(MergingMediaSource(true, prog.createMediaSource(mi(v.url)), prog.createMediaSource(mi(a.url))), v.height, false)
        if (a != null) return Built(prog.createMediaSource(mi(a.url)), 0, false)
        throw IllegalStateException("No playable stream")
    }

    /** Auto: any quality up to [cap] (the player picks from the connection). Manual: exactly that height. */
    private fun applyTrackLimits(adaptive: Boolean, cap: Int, manual: Int?) {
        val b = player.trackSelectionParameters.buildUpon()
        if (adaptive && manual != null) b.setMaxVideoSize(Int.MAX_VALUE, manual).setMinVideoSize(0, manual)
        else b.setMaxVideoSize(Int.MAX_VALUE, if (adaptive) cap else Int.MAX_VALUE).setMinVideoSize(0, 0)
        player.trackSelectionParameters = b.build()
    }

    /**
     * Quality picker. null = Auto. Inside the same codec family the change is instant (no reload,
     * same position); a height only offered as VP9 (1440p / 4K) rebuilds the stream at the same spot.
     */
    fun setQuality(height: Int?) {
        val cur = _now.value ?: return
        val info = cur.info ?: return
        if (cur.adaptive && !info.isLive) {
            val cap = StreamPicker.targetHeight(appCtx, NexaApp.settings.value, height)
            val sameFamily = Dash.videoFamily(info, cap).map { it.height }.let { hs -> height == null || height in hs } &&
                Dash.videoFamily(info, cap).firstOrNull()?.mime == Dash.videoFamily(info, cur.manualHeight ?: StreamPicker.targetHeight(appCtx, NexaApp.settings.value, null)).firstOrNull()?.mime
            if (sameFamily) {
                applyTrackLimits(true, cap, height)
                _now.value = cur.copy(manualHeight = height, height = height ?: cap)
                return
            }
        }
        rebuild(cur, cur.audioOnly, height, cur.audioTrackId)
    }

    /** Dubbed-audio picker: switches the language and keeps the position. null = original. */
    fun setAudioTrack(trackId: String?) {
        val cur = _now.value ?: return
        val info = cur.info ?: return
        val orig = StreamPicker.originalTrackId(info)
        rebuild(cur, cur.audioOnly, cur.manualHeight, trackId?.takeIf { it != orig })
    }

    /** Re-creates the stream from the already-loaded player response (fast: no new request). */
    private fun rebuild(cur: NowPlaying, audio: Boolean, manual: Int?, trackId: String?) {
        val info = cur.info ?: return
        val pos = player.currentPosition
        val wasPlaying = player.playWhenReady
        runCatching {
            val height = StreamPicker.targetHeight(appCtx, NexaApp.settings.value, manual)
            val built = buildSource(info, audio, height, cur.item, trackId, manual)
            applyTrackLimits(built.adaptive, height, manual)
            player.setMediaSource(built.source, pos)
            player.prepare()
            player.playWhenReady = wasPlaying
            _now.value = cur.copy(audioOnly = audio, height = built.height, manualHeight = manual, audioTrackId = trackId, adaptive = built.adaptive)
        }.onFailure { load(cur.item, startMs = pos, forceAudio = audio, forceHeight = manual) }
    }

    private fun loadExtras(item: VideoItem, info: StreamInfo) {
        val s = NexaApp.settings.value
        val id = item.id
        fun upd(f: (NowPlaying) -> NowPlaying) { _now.value?.let { if (it.item.id == id) _now.value = f(it) } }
        if (s.showDislikes) scope.launch {
            val d = withContext(Dispatchers.IO) { Community.dislikes(id) }
            upd { it.copy(dislikes = d) }
        }
        if (s.deArrow) scope.launch {
            val d = withContext(Dispatchers.IO) { Community.deArrow(id) }
            upd { it.copy(deArrowTitle = d?.title) }
        }
        if (s.subtitles) scope.launch { selectCaption(pickCaptionLang(info, s.subtitleLang)) }
        if (item.isMusic || item.channel.endsWith(" - Topic")) scope.launch { loadLyrics() }
    }

    private fun pickCaptionLang(info: StreamInfo, pref: String): String? {
        val tracks = info.captions
        return (tracks.firstOrNull { it.lang.startsWith(pref) && !it.auto } ?: tracks.firstOrNull { it.lang.startsWith(pref) }
            ?: tracks.firstOrNull { it.lang.startsWith("en") } ?: tracks.firstOrNull())?.lang
    }

    fun selectCaption(lang: String?) {
        val cur = _now.value ?: return
        val info = cur.info ?: return
        if (lang == null) { _now.value = cur.copy(captions = emptyList(), captionLang = null); return }
        val track = info.captions.firstOrNull { it.lang == lang } ?: return
        scope.launch {
            val cues = withContext(Dispatchers.IO) { Community.captions(track) }
            _now.value?.let { if (it.item.id == cur.item.id) _now.value = it.copy(captions = cues, captionLang = lang) }
        }
    }

    fun loadLyrics() {
        val cur = _now.value ?: return
        if (cur.lyrics != null) return
        scope.launch {
            val artist = cur.item.channel.removeSuffix(" - Topic")
            val l = withContext(Dispatchers.IO) { Community.lyrics(artist, cur.item.title, cur.info?.lengthSec ?: cur.item.durationSec) }
            _now.value?.let { if (it.item.id == cur.item.id) _now.value = it.copy(lyrics = l ?: Lyrics(emptyList(), null)) }
        }
    }

    // ----------------------------------------------------------- controls
    fun togglePlay() { if (player.isPlaying) player.pause() else { if (!kidsAllowed()) return; if (player.playbackState == Player.STATE_IDLE) player.prepare(); player.play() } }
    fun seekTo(ms: Long) = player.seekTo(ms.coerceAtLeast(0))
    fun seekBy(ms: Long) = player.seekTo((player.currentPosition + ms).coerceAtLeast(0))
    fun setSpeed(v: Float) { player.playbackParameters = PlaybackParameters(v.coerceIn(0.25f, 2f)) }
    fun stop() {
        _now.value?.let { NexaApp.library.savePosition(it.item.id, player.currentPosition) }
        loadJob?.cancel(); player.stop(); player.clearMediaItems()
        _now.value = null; _queue.value = emptyList(); _index.value = 0
        releaseController()
        appCtx.stopService(Intent(appCtx, PlaybackService::class.java))
    }

    fun sleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null || minutes <= 0) { _sleepAt.value = null; return }
        val at = System.currentTimeMillis() + minutes * 60_000L
        _sleepAt.value = at
        sleepJob = scope.launch { delay(minutes * 60_000L); player.pause(); _sleepAt.value = null }
    }

    // ------------------------------------------------------- equalizer
    fun equalizerInfo(): Equalizer? = equalizer

    fun applyEqualizer(s: Settings) {
        runCatching {
            if (equalizer == null) equalizer = Equalizer(0, audioSessionId)
            val eq = equalizer!!
            eq.enabled = s.eqEnabled
            if (s.eqEnabled) {
                if (s.eqPreset >= 0 && s.eqPreset < eq.numberOfPresets) eq.usePreset(s.eqPreset.toShort())
                else s.eqBands.forEachIndexed { i, mb -> if (i < eq.numberOfBands) eq.setBandLevel(i.toShort(), mb.toShort()) }
            }
        }
        runCatching {
            if (bass == null) bass = BassBoost(0, audioSessionId)
            bass!!.enabled = s.eqEnabled && s.bassBoost > 0
            if (bass!!.strengthSupported && s.bassBoost > 0) bass!!.setStrength(s.bassBoost.coerceIn(0, 1000).toShort())
        }
    }

    // ------------------------------------------------- ticker: saved position
    // and kids-mode daily limit.
    private fun startTicker() {
        tickJob?.cancel()
        tickJob = scope.launch {
            var lastSave = 0L
            var lastTick = System.currentTimeMillis()
            while (isActive) {
                delay(400)
                val nowMs = System.currentTimeMillis()
                val dt = nowMs - lastTick; lastTick = nowMs
                val cur = _now.value ?: continue
                runCatching { blackScreenWatchdog(cur, nowMs) }
                if (!player.isPlaying) continue
                val pos = player.currentPosition
                if (nowMs - lastSave > 5000) {
                    lastSave = nowMs
                    // One short line every 5 s while playing (no personal data): lets the CI emulator test
                    // prove that playback really advances in the background and with the screen locked.
                    android.util.Log.i("NexaPos", "id=${cur.item.id} pos=$pos h=${cur.height} adaptive=${cur.adaptive}")
                }
                if (lastSave == nowMs && !cur.item.isMusic) {
                    NexaApp.library.savePosition(cur.item.id, pos)
                }
                val s = NexaApp.settings.value
                if (s.kidsMode) {
                    NexaApp.settings.addKidsUsage(dt)
                    if (NexaApp.settings.kidsUsedTodayMs() >= s.kidsLimitMin * 60_000L) {
                        player.pause(); _kidsLimitHit.value = true
                    }
                }
            }
        }
    }

    private fun kidsAllowed(): Boolean {
        val s = NexaApp.settings.value
        if (!s.kidsMode) return true
        val ok = NexaApp.settings.kidsUsedTodayMs() < s.kidsLimitMin * 60_000L
        if (!ok) _kidsLimitHit.value = true
        return ok
    }

    fun dismissKidsLimit() { _kidsLimitHit.value = false }

    fun sessionActivity(context: Context): ComponentName = ComponentName(context, com.nexa.tube.MainActivity::class.java)
}
