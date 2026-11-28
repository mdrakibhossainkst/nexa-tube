package com.nexa.tube.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteOrder

/**
 * Real MP3 output for "download as audio".
 *
 * The audio stream (AAC in M4A) is decoded on the phone with Android's own MediaCodec into PCM and
 * encoded to MP3 with jump3r (a pure-Java port of LAME, LGPL 2.1, used unmodified as a library).
 * No native code and no FFmpeg, so it works the same on every phone.
 */
class Mp3Encoder(sampleRate: Int, private val channels: Int, bitrateKbps: Int = 192, quality: Int = 5) {
    private val lame = Lame()
    private val gfp: LameGlobalFlags

    init {
        val ga = GainAnalysis(); val bs = BitStream(); val p = Presets(); val qupvt = QuantizePVT(); val qu = Quantize()
        val vbr = VBRTag(); val ver = Version(); val id3 = ID3Tag(); val rv = Reservoir(); val tak = Takehiro()
        val mpg = MPGLib(); val intf = Interface(); val common = Common()
        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)
        gfp = lame.lame_init()
        gfp.num_channels = channels.coerceIn(1, 2)
        gfp.in_samplerate = sampleRate
        gfp.brate = bitrateKbps
        gfp.quality = quality
        id3.id3tag_init(gfp)
        gfp.write_id3tag_automatic = false
        gfp.findReplayGain = false
        val rc = lame.lame_init_params(gfp)
        require(rc >= 0) { "MP3 encoder setup failed ($rc)" }
    }

    private var buf = ByteArray(0)

    /** Encode interleaved 16-bit PCM samples (count = total shorts in [pcm]). */
    fun encode(pcm: ShortArray, count: Int, out: OutputStream) {
        val frames = count / channels
        if (frames <= 0) return
        val l = IntArray(frames); val r = IntArray(frames)
        if (channels >= 2) {
            for (i in 0 until frames) { l[i] = pcm[i * channels].toInt() shl 16; r[i] = pcm[i * channels + 1].toInt() shl 16 }
        } else {
            for (i in 0 until frames) { l[i] = pcm[i].toInt() shl 16; r[i] = l[i] }
        }
        val need = (frames * 5 / 4) + 7200
        if (buf.size < need) buf = ByteArray(need)
        val n = lame.lame_encode_buffer_int(gfp, l, r, frames, buf, 0, buf.size)
        check(n >= 0) { "MP3 encode error ($n)" }
        if (n > 0) out.write(buf, 0, n)
    }

    fun finish(out: OutputStream) {
        if (buf.size < 7200) buf = ByteArray(7200)
        val n = lame.lame_encode_flush(gfp, buf, 0, buf.size)
        if (n > 0) out.write(buf, 0, n)
        runCatching { lame.lame_close(gfp) }
    }

    companion object {
        /** Minimal ID3v2.3 tag (title + artist, UTF-16) so music apps show the song name. */
        fun id3(title: String, artist: String): ByteArray {
            fun frame(id: String, text: String): ByteArray {
                val body = byteArrayOf(1) + byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
                val s = body.size
                return id.toByteArray(Charsets.ISO_8859_1) + byteArrayOf((s ushr 24).toByte(), (s ushr 16).toByte(), (s ushr 8).toByte(), s.toByte(), 0, 0) + body
            }
            val frames = frame("TIT2", title) + frame("TPE1", artist)
            val size = frames.size
            val syncsafe = byteArrayOf(((size shr 21) and 0x7F).toByte(), ((size shr 14) and 0x7F).toByte(), ((size shr 7) and 0x7F).toByte(), (size and 0x7F).toByte())
            return "ID3".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(3, 0, 0) + syncsafe + frames
        }

        /**
         * Decode the downloaded M4A/WebM audio with MediaCodec and write an MP3 file.
         * [onProgress] gets 0..1 based on the decoded position.
         */
        fun transcode(src: File, dst: File, title: String, artist: String, bitrateKbps: Int = 192, onProgress: (Float) -> Unit) {
            val ex = MediaExtractor()
            ex.setDataSource(src.absolutePath)
            var track = -1
            for (i in 0 until ex.trackCount) if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; break }
            require(track >= 0) { "No audio track to convert" }
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            var enc: Mp3Encoder? = null
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val info = MediaCodec.BufferInfo()
            var pcm = ShortArray(0)
            BufferedOutputStream(FileOutputStream(dst), 1 shl 16).use { out ->
                out.write(id3(title, artist))
                var inDone = false; var outDone = false
                while (!outDone) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    if (!inDone) {
                        val ii = codec.dequeueInputBuffer(10_000)
                        if (ii >= 0) {
                            val ib = codec.getInputBuffer(ii)!!
                            val n = ex.readSampleData(ib, 0)
                            if (n < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val oi = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = codec.outputFormat
                            channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT); rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        oi >= 0 -> {
                            if (info.size > 0) {
                                val ob = codec.getOutputBuffer(oi)!!
                                ob.position(info.offset); ob.limit(info.offset + info.size)
                                val sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                                val count = sb.remaining()
                                if (pcm.size < count) pcm = ShortArray(count)
                                sb.get(pcm, 0, count)
                                val e = enc ?: Mp3Encoder(rate, channels.coerceIn(1, 2), bitrateKbps).also { enc = it }
                                if (channels > 2) {
                                    // Down-mix surround to the first two channels.
                                    val frames = count / channels
                                    val st = ShortArray(frames * 2)
                                    for (f in 0 until frames) { st[f * 2] = pcm[f * channels]; st[f * 2 + 1] = pcm[f * channels + 1] }
                                    e.encode(st, st.size, out)
                                } else e.encode(pcm, count, out)
                                if (durUs > 0) onProgress((info.presentationTimeUs.toFloat() / durUs).coerceIn(0f, 1f))
                            }
                            codec.releaseOutputBuffer(oi, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                        }
                    }
                }
                enc?.finish(out) ?: error("No audio decoded")
            }
            runCatching { codec.stop() }; codec.release(); ex.release()
        }
    }
}
