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
    val segments: List<Segment> = emptyList(),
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
    private val _skipped = MutableStateFlow<String?>(null)
    val skipped: StateFlow<String?> = _skipped.asStateFlow()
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
        player = ExoPlayer.Builder(appCtx)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player.audioSessionId = audioSessionId
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) onEnded()
            }
            override fun onPlayerError(error: PlaybackException) {
                val cur = _now.value ?: return
                // Stream URLs expire after some hours: refresh once and continue from the same spot.
                // If YouTube refuses one client's URLs mid-stream (HTTP 403), the next client is tried.
                if (error.errorCode in listOf(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) &&
                    cur.info != null && streamRetries < InnerTube.playerClientCount) {
                    streamRetries++
                    val pos = player.currentPosition
                    load(cur.item, startMs = pos, forceAudio = cur.audioOnly, forceHeight = cur.height, client = streamRetries - 1, isRetry = true)
                } else {
                    _now.value = cur.copy(loading = false, error = error.errorCodeName)
                }
            }
        })
        applyEqualizer(NexaApp.settings.value)
        startTicker()
    }

    private fun ensureService() {
        val i = Intent(appCtx, PlaybackService::class.java)
        // Plain start (app is in the foreground when the user taps play); the
        // MediaSessionService promotes itself to foreground once playback runs.
        runCatching { appCtx.startService(i) }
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
        load(cur.item, startMs = player.currentPosition, forceAudio = audio ?: cur.audioOnly, forceHeight = height)
    }

    private var streamRetries = 0

    private fun load(item: VideoItem, startMs: Long = -1, forceAudio: Boolean? = null, forceHeight: Int? = null, client: Int = 0, isRetry: Boolean = false) {
        if (!isRetry) streamRetries = 0
        loadJob?.cancel()
        ensureService()
        val s = NexaApp.settings.value
        val audio = forceAudio ?: (s.audioOnly || item.isMusic)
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
                val height = StreamPicker.targetHeight(appCtx, s, forceHeight)
                val (source, usedHeight) = buildSource(info, audio, height, full)
                player.setMediaSource(source)
                player.playbackParameters = PlaybackParameters(s.defaultSpeed)
                player.prepare()
                val resume = if (startMs >= 0) startMs else if (s.resumePlayback && !full.isMusic) NexaApp.library.positionOf(item.id) else 0
                if (resume > 5000 && (info.lengthSec == 0 || resume < info.lengthSec * 1000L - 10_000)) player.seekTo(resume)
                player.playWhenReady = true
                _now.value = NowPlaying(item = full, info = info, loading = false, audioOnly = audio, height = usedHeight)
                NexaApp.library.addHistory(full)
                loadExtras(full, info)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _now.value = NowPlaying(item = item, loading = false, error = e.message ?: "Error", audioOnly = audio)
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
        .setConnectTimeoutMs(20_000)
        .setReadTimeoutMs(30_000)

    private fun buildSource(info: StreamInfo, audio: Boolean, height: Int, item: VideoItem): Pair<MediaSource, Int> {
        val meta = MediaMetadata.Builder()
            .setTitle(item.title).setArtist(item.channel)
            .setArtworkUri(Uri.parse(item.thumbnail.ifEmpty { info.thumbnail }))
            .build()
        val f = httpFactory(info)
        fun mi(url: String) = MediaItem.Builder().setUri(url).setMediaId(info.id).setMediaMetadata(meta).build()
        if (info.isLive && info.hlsUrl != null) {
            return HlsMediaSource.Factory(f).createMediaSource(mi(info.hlsUrl)) to 0
        }
        // The iOS client's direct URLs stop after ~1 MB without an iOS attestation token,
        // but its HLS manifest plays through, so prefer HLS whenever that client gave one.
        if (info.userAgent == InnerTube.IOS_UA && info.hlsUrl != null) {
            return HlsMediaSource.Factory(f).createMediaSource(mi(info.hlsUrl)) to 0
        }
        val prog = ProgressiveMediaSource.Factory(f)
        val lowData = NexaApp.settings.value.let { it.dataSaver && it.dataSaverQuality <= 360 } && StreamPicker.isMetered(appCtx)
        val a = StreamPicker.bestAudio(info, lowData && audio)
        if (audio && a != null) return prog.createMediaSource(mi(a.url)) to 0
        val v = StreamPicker.bestVideo(info, height)
        if (v != null && a != null && v.height > 360) {
            val src = MergingMediaSource(true, prog.createMediaSource(mi(v.url)), prog.createMediaSource(mi(a.url)))
            return src to v.height
        }
        val m = StreamPicker.muxed(info)
        if (m != null) return prog.createMediaSource(mi(m.url)) to m.height
        if (v != null && a != null) return MergingMediaSource(true, prog.createMediaSource(mi(v.url)), prog.createMediaSource(mi(a.url))) to v.height
        if (a != null) return prog.createMediaSource(mi(a.url)) to 0
        throw IllegalStateException("No playable stream")
    }

    private fun loadExtras(item: VideoItem, info: StreamInfo) {
        val s = NexaApp.settings.value
        val id = item.id
        fun upd(f: (NowPlaying) -> NowPlaying) { _now.value?.let { if (it.item.id == id) _now.value = f(it) } }
        if (s.sponsorBlock) scope.launch {
            val seg = withContext(Dispatchers.IO) { Community.sponsorSegments(id, s.sponsorCategories) }
            upd { it.copy(segments = seg) }
        }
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
        appCtx.stopService(Intent(appCtx, PlaybackService::class.java))
    }

    fun sleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null || minutes <= 0) { _sleepAt.value = null; return }
        val at = System.currentTimeMillis() + minutes * 60_000L
        _sleepAt.value = at
        sleepJob = scope.launch { delay(minutes * 60_000L); player.pause(); _sleepAt.value = null }
    }

    fun clearSkipped() { _skipped.value = null }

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

    // ------------------------------------------------- ticker: SponsorBlock,
    // saved position and kids-mode daily limit.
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
                if (!player.isPlaying) continue
                val pos = player.currentPosition
                val seg = cur.segments.firstOrNull { pos >= it.startMs && pos < it.endMs - 500 }
                if (seg != null) {
                    player.seekTo(seg.endMs)
                    _skipped.value = seg.category
                }
                if (nowMs - lastSave > 5000 && !cur.item.isMusic) {
                    lastSave = nowMs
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
