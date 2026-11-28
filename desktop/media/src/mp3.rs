//! M4A (AAC-LC, fragmented or plain) -> MP3 (CBR) conversion.
//!
//! Container parsing is our own (`demux`), AAC decoding is Symphonia's pure
//! Rust decoder, MP3 encoding is LAME (bundled, statically compiled).

use crate::demux::{aac_config, parse_file, take_track};
use crate::id3::build_id3v23;
use mp3lame_encoder::{Bitrate, Builder, FlushNoGap, InterleavedPcm, Mode, Quality, VbrMode};
use std::fs::File;
use std::io::{BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::num::NonZeroU32;
use std::path::{Path, PathBuf};
use symphonia::core::audio::SampleBuffer;
use symphonia::core::codecs::{CodecParameters, Decoder, DecoderOptions, CODEC_TYPE_AAC};
use symphonia::core::formats::Packet;
use symphonia::default::codecs::AacDecoder;

const BITRATES: [(u32, Bitrate); 16] = [
    (8, Bitrate::Kbps8),
    (16, Bitrate::Kbps16),
    (24, Bitrate::Kbps24),
    (32, Bitrate::Kbps32),
    (40, Bitrate::Kbps40),
    (48, Bitrate::Kbps48),
    (64, Bitrate::Kbps64),
    (80, Bitrate::Kbps80),
    (96, Bitrate::Kbps96),
    (112, Bitrate::Kbps112),
    (128, Bitrate::Kbps128),
    (160, Bitrate::Kbps160),
    (192, Bitrate::Kbps192),
    (224, Bitrate::Kbps224),
    (256, Bitrate::Kbps256),
    (320, Bitrate::Kbps320),
];

/// Nearest legal MP3 bitrate.
fn pick_bitrate(kbps: u32) -> Bitrate {
    BITRATES
        .iter()
        .min_by_key(|(k, _)| (*k as i64 - kbps as i64).abs())
        .map(|(_, b)| *b)
        .unwrap_or(Bitrate::Kbps192)
}

pub fn convert(
    input: &Path,
    out: &Path,
    kbps: u32,
    title: Option<&str>,
    artist: Option<&str>,
    progress: &mut dyn FnMut(f32),
) -> Result<(), String> {
    let mf = parse_file(input)?;
    let movie_ts = mf.movie_timescale.max(1) as u64;
    let track = take_track(mf, b"soun").ok_or_else(|| format!("{} has no audio track", input.display()))?;
    let cfg = aac_config(&track.stsd)?;
    match cfg.object_type {
        2 => {}
        5 | 29 => return Err("HE-AAC (SBR/PS) audio is not supported; use the AAC-LC stream (itag 140)".into()),
        o => return Err(format!("unsupported AAC object type {} (only AAC-LC is supported)", o)),
    }
    if cfg.channels == 0 {
        return Err("AAC stream has an unknown channel layout".into());
    }
    let sr = cfg.sample_rate;
    if sr == 0 {
        return Err("AAC stream has no sample rate".into());
    }

    // Decoder.
    let mut params = CodecParameters::new();
    params.for_codec(CODEC_TYPE_AAC).with_sample_rate(sr).with_extra_data(cfg.asc.clone().into_boxed_slice());
    let mut decoder =
        AacDecoder::try_new(&params, &DecoderOptions::default()).map_err(|e| format!("AAC decoder init failed: {}", e))?;

    // Encoder: CBR, joint stereo, keep sample rate where MPEG-1 allows it.
    let lame_err = |e: mp3lame_encoder::BuildError| format!("MP3 encoder setup failed: {}", e);
    let mut b = Builder::new().ok_or("cannot create MP3 encoder")?;
    b.set_num_channels(2).map_err(lame_err)?;
    b.set_sample_rate(sr).map_err(lame_err)?;
    if matches!(sr, 32000 | 44100 | 48000) {
        b.set_output_sample_rate(NonZeroU32::new(sr)).map_err(lame_err)?;
    }
    b.set_brate(pick_bitrate(kbps)).map_err(lame_err)?;
    b.set_mode(Mode::JointStereo).map_err(lame_err)?;
    b.set_quality(Quality::NearBest).map_err(lame_err)?;
    b.set_vbr_mode(VbrMode::Off).map_err(lame_err)?;
    // The LAME/Info tag frame stores exact length + encoder delay/padding
    // (gapless playback, exact duration display).
    b.set_to_write_vbr_tag(true).map_err(lame_err)?;
    let mut enc = b.build().map_err(lame_err)?;

    // Edit list: skip encoder priming at start, trim padding at the end.
    let ts = track.timescale.max(1) as u64;
    let skip_frames = track.edit_media_time.map(|m| m.max(0) as u64 * sr as u64 / ts).unwrap_or(0);
    let total_media = track.media_duration() * sr as u64 / ts;
    let keep_frames = match track.edit_duration {
        Some(d) => (d as u128 * sr as u128 / movie_ts as u128) as u64,
        None => total_media.saturating_sub(skip_frames),
    };

    let tmp: PathBuf = {
        let mut s = out.as_os_str().to_owned();
        s.push(".part");
        PathBuf::from(s)
    };
    let result = (|| -> Result<(), String> {
        let mut src = BufReader::with_capacity(1 << 18, File::open(input).map_err(|e| format!("cannot open {}: {}", input.display(), e))?);
        // Read+write: the LAME tag placeholder is verified and patched at the end.
        let file = std::fs::OpenOptions::new()
            .read(true)
            .write(true)
            .create(true)
            .truncate(true)
            .open(&tmp)
            .map_err(|e| format!("cannot create {}: {}", tmp.display(), e))?;
        let mut w = BufWriter::with_capacity(1 << 20, file);
        let werr = |e: std::io::Error| format!("write error: {}", e);

        let id3 = build_id3v23(title, artist);
        w.write_all(&id3).map_err(werr)?;
        let audio_start = id3.len() as u64;

        let mut pos = u64::MAX;
        let mut pkt = Vec::new();
        let mut sample_buf: Option<SampleBuffer<f32>> = None;
        let mut stereo: Vec<f32> = Vec::new();
        let mut mp3: Vec<u8> = Vec::new();
        let mut decoded_frames = 0u64; // frames produced by the decoder
        let mut written_frames = 0u64; // frames handed to the encoder
        let mut errors = 0usize;
        let mut ts_acc = 0u64;
        let n = track.samples.len();
        let mut last_report = -1.0f32;
        progress(0.0);

        for (i, s) in track.samples.iter().enumerate() {
            if written_frames >= keep_frames {
                break;
            }
            if pos != s.offset {
                src.seek(SeekFrom::Start(s.offset)).map_err(|e| format!("seek error: {}", e))?;
            }
            pkt.resize(s.size as usize, 0);
            src.read_exact(&mut pkt).map_err(|e| format!("read error: {}", e))?;
            pos = s.offset + s.size as u64;

            let packet = Packet::new_from_slice(0, ts_acc, s.duration as u64, &pkt);
            ts_acc += s.duration as u64;

            stereo.clear();
            match decoder.decode(&packet) {
                Ok(buf) => {
                    let frames = buf.frames();
                    let ch = buf.spec().channels.count();
                    let spec = *buf.spec();
                    let need = buf.capacity() as u64;
                    let sb = match &mut sample_buf {
                        Some(sb) if sb.capacity() >= frames * ch => sb,
                        _ => sample_buf.insert(SampleBuffer::<f32>::new(need.max(frames as u64), spec)),
                    };
                    sb.copy_interleaved_ref(buf);
                    let data = sb.samples();
                    stereo.reserve(frames * 2);
                    for f in 0..frames {
                        let l = data.get(f * ch).copied().unwrap_or(0.0);
                        let r = if ch >= 2 { data.get(f * ch + 1).copied().unwrap_or(0.0) } else { l };
                        stereo.push(l);
                        stereo.push(r);
                    }
                }
                Err(_) => {
                    // Corrupt frame: substitute silence to keep A/V timing.
                    errors += 1;
                    if errors > 50 && errors * 2 > i + 1 {
                        return Err("too many AAC decode errors; the file is probably corrupt".into());
                    }
                    let frames = (s.duration as u64 * sr as u64 / ts) as usize;
                    stereo.resize(frames * 2, 0.0);
                }
            }

            // Apply start skip / end trim in frames.
            let frames = (stereo.len() / 2) as u64;
            let start = skip_frames.saturating_sub(decoded_frames).min(frames);
            decoded_frames += frames;
            let avail = frames - start;
            let take = avail.min(keep_frames - written_frames);
            if take > 0 {
                let a = (start * 2) as usize;
                let slice = &stereo[a..a + (take * 2) as usize];
                mp3.clear();
                mp3.reserve(mp3lame_encoder::max_required_buffer_size(take as usize));
                enc.encode_to_vec(InterleavedPcm(slice), &mut mp3).map_err(|e| format!("MP3 encode error: {}", e))?;
                w.write_all(&mp3).map_err(werr)?;
                written_frames += take;
            }

            let p = (i + 1) as f32 / n as f32;
            if p - last_report >= 0.005 {
                last_report = p;
                progress(p.min(0.999));
            }
        }
        if written_frames == 0 {
            return Err("no audio could be decoded".into());
        }
        mp3.clear();
        mp3.reserve(7200 * 2);
        enc.flush_to_vec::<FlushNoGap>(&mut mp3).map_err(|e| format!("MP3 encode error: {}", e))?;
        w.write_all(&mp3).map_err(werr)?;

        // Fill in the LAME/Info tag: LAME reserved an empty frame for it at
        // the start of the MP3 stream (right after our ID3 tag).
        let mut tag = Vec::with_capacity(enc.lame_tag_size().max(1));
        let mut file = w.into_inner().map_err(|e| format!("write error: {}", e.error()))?;
        if enc.lame_tag_size() > 0 {
            if let Some(len) = enc.lame_tag_encode_to_vec(&mut tag) {
                let len = len.get();
                // Only overwrite if the reserved frame is really there: LAME
                // emits a frame header followed by zeros as placeholder.
                let mut existing = vec![0u8; len];
                file.seek(SeekFrom::Start(audio_start)).map_err(werr)?;
                let ok = len > 40
                    && file.read_exact(&mut existing).is_ok()
                    && existing[0] == 0xFF
                    && existing[1] & 0xE0 == 0xE0
                    && existing[4..40].iter().all(|&b| b == 0);
                if ok {
                    file.seek(SeekFrom::Start(audio_start)).map_err(werr)?;
                    file.write_all(&tag[..len]).map_err(werr)?;
                }
            }
        }
        file.sync_all().map_err(werr)?;
        drop(file);
        if out.exists() {
            let _ = std::fs::remove_file(out);
        }
        std::fs::rename(&tmp, out).map_err(|e| format!("cannot move result to {}: {}", out.display(), e))?;
        Ok(())
    })();
    if result.is_err() {
        let _ = std::fs::remove_file(&tmp);
    } else {
        progress(1.0);
    }
    result
}
