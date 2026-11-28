//! Muxer: writes one regular (non-fragmented) MP4 with `moov` before `mdat`
//! from a video track and an audio track produced by `demux`.

use crate::bmff::{make_box, make_container, make_full_box, W};
use crate::demux::{visual_size, Track};
use std::fs::File;
use std::io::{BufWriter, Read, Seek, SeekFrom, Write};
use std::path::Path;

/// Movie timescale used in mvhd / tkhd / elst.
const MOVIE_TIMESCALE: u32 = 1000;
/// Test hook: force 64-bit chunk offsets and a 64-bit mdat header even for
/// small files, so the >4 GiB code path can be verified quickly.
pub static FORCE_64BIT: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/// Target interleave chunk length in seconds.
const CHUNK_SECONDS: u64 = 1;

/// One input track plus the file it lives in.
pub struct Input<'a> {
    pub track: &'a Track,
    pub path: &'a Path,
}

/// A run of consecutive samples of one track stored contiguously in `mdat`.
struct Chunk {
    track: usize,
    first: usize,
    count: usize,
    bytes: u64,
}

/// Per-track values derived once for writing.
struct Prepared {
    /// Shift added to every composition offset so none is negative.
    cto_shift: i64,
    media_duration: u64,
    /// media_time of the output edit list (media timescale).
    edit_media_time: u64,
    /// Edit / track duration in movie timescale.
    track_duration: u64,
    needs_ctts: bool,
    all_sync: bool,
}

fn prepare(t: &Track) -> Prepared {
    let min_cto = t.samples.iter().map(|s| s.cto as i64).min().unwrap_or(0);
    let cto_shift = if min_cto < 0 { -min_cto } else { 0 };
    let media_duration = t.media_duration();

    // Earliest presentation time after the shift.
    // Earliest presentation time and end of the last presented sample.
    let mut dts = 0i64;
    let mut pts_min = i64::MAX;
    let mut pts_end = 0i64;
    for s in &t.samples {
        let pts = dts + s.cto as i64 + cto_shift;
        pts_min = pts_min.min(pts);
        pts_end = pts_end.max(pts + s.duration as i64);
        dts += s.duration as i64;
    }
    if pts_min == i64::MAX {
        pts_min = 0;
    }
    let edit_media_time = match t.edit_media_time {
        Some(m) => (m + cto_shift).max(0) as u64,
        None if t.is_video() => pts_min.max(0) as u64,
        None => 0,
    };
    // The edit covers everything from media_time to the end of the last
    // presented frame (with B-frames that is later than the sum of decode
    // durations minus media_time).
    let pts_end = (pts_end.max(0) as u64).max(media_duration);
    let edit_media_time = edit_media_time.min(pts_end);
    let edit_len = pts_end - edit_media_time;
    let track_duration =
        ((edit_len as u128 * MOVIE_TIMESCALE as u128 + t.timescale as u128 / 2) / t.timescale as u128) as u64;
    Prepared {
        cto_shift,
        media_duration,
        edit_media_time,
        track_duration,
        needs_ctts: t.samples.iter().any(|s| s.cto as i64 + cto_shift != 0),
        all_sync: t.samples.iter().all(|s| s.sync),
    }
}

/// Splits both tracks into ~1 s chunks, alternating video and audio.
fn plan_chunks(tracks: &[&Track]) -> Vec<Chunk> {
    let mut chunks = Vec::new();
    let mut idx = vec![0usize; tracks.len()];
    let mut dts = vec![0u64; tracks.len()];
    let mut k: u64 = 1;
    loop {
        let mut all_done = true;
        for (ti, t) in tracks.iter().enumerate() {
            let limit = k as u128 * CHUNK_SECONDS as u128 * t.timescale as u128;
            let start = idx[ti];
            let mut bytes = 0u64;
            while idx[ti] < t.samples.len() && (dts[ti] as u128) < limit {
                let s = &t.samples[idx[ti]];
                dts[ti] += s.duration as u64;
                bytes += s.size as u64;
                idx[ti] += 1;
            }
            if idx[ti] > start {
                chunks.push(Chunk { track: ti, first: start, count: idx[ti] - start, bytes });
            }
            if idx[ti] < t.samples.len() {
                all_done = false;
            }
        }
        if all_done {
            break;
        }
        k += 1;
    }
    chunks
}

/// File type brand of the output.
#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Brand {
    /// Generic MP4 (video + audio).
    Mp4,
    /// Audio-only M4A.
    M4a,
}

fn ftyp(brand: Brand) -> Vec<u8> {
    let mut w = W::new();
    match brand {
        Brand::Mp4 => {
            w.bytes(b"isom").u32(0x200).bytes(b"isom").bytes(b"iso2").bytes(b"avc1").bytes(b"mp41");
        }
        Brand::M4a => {
            w.bytes(b"M4A ").u32(0x200).bytes(b"M4A ").bytes(b"mp42").bytes(b"isom").bytes(b"iso2");
        }
    }
    make_box(b"ftyp", &w.0)
}

const MATRIX: [u32; 9] = [0x0001_0000, 0, 0, 0, 0x0001_0000, 0, 0, 0, 0x4000_0000];

fn mvhd(duration: u64, next_track_id: u32) -> Vec<u8> {
    let mut w = W::new();
    let v1 = duration > u32::MAX as u64;
    if v1 {
        w.u64(0).u64(0).u32(MOVIE_TIMESCALE).u64(duration);
    } else {
        w.u32(0).u32(0).u32(MOVIE_TIMESCALE).u32(duration as u32);
    }
    w.u32(0x0001_0000).u16(0x0100).zeros(10);
    for m in MATRIX {
        w.u32(m);
    }
    w.zeros(24).u32(next_track_id);
    make_full_box(b"mvhd", if v1 { 1 } else { 0 }, 0, &w.0)
}

fn tkhd(t: &Track, track_id: u32, duration: u64) -> Vec<u8> {
    let mut w = W::new();
    let v1 = duration > u32::MAX as u64;
    if v1 {
        w.u64(0).u64(0).u32(track_id).u32(0).u64(duration);
    } else {
        w.u32(0).u32(0).u32(track_id).u32(0).u32(duration as u32);
    }
    w.zeros(8).u16(0); // reserved, layer
    w.u16(if t.is_audio() { 1 } else { 0 }); // alternate group
    w.u16(if t.is_audio() { 0x0100 } else { 0 }).u16(0); // volume, reserved
    for m in MATRIX {
        w.u32(m);
    }
    let (mut wd, mut ht) = (t.tkhd_width, t.tkhd_height);
    if t.is_video() && (wd == 0 || ht == 0) {
        if let Some((vw, vh)) = visual_size(&t.stsd) {
            wd = (vw as u32) << 16;
            ht = (vh as u32) << 16;
        }
    }
    if !t.is_video() {
        wd = 0;
        ht = 0;
    }
    w.u32(wd).u32(ht);
    // flags: enabled | in movie | in preview
    make_full_box(b"tkhd", if v1 { 1 } else { 0 }, 0x7, &w.0)
}

fn edts(p: &Prepared) -> Vec<u8> {
    let mut w = W::new();
    let v1 = p.track_duration > u32::MAX as u64 || p.edit_media_time > i32::MAX as u64;
    w.u32(1);
    if v1 {
        w.u64(p.track_duration).i64(p.edit_media_time as i64);
    } else {
        w.u32(p.track_duration as u32).i32(p.edit_media_time as i32);
    }
    w.u16(1).u16(0); // media rate 1.0
    make_container(b"edts", &[make_full_box(b"elst", if v1 { 1 } else { 0 }, 0, &w.0)])
}

fn mdhd(t: &Track, p: &Prepared) -> Vec<u8> {
    let mut w = W::new();
    let v1 = p.media_duration > u32::MAX as u64;
    if v1 {
        w.u64(0).u64(0).u32(t.timescale).u64(p.media_duration);
    } else {
        w.u32(0).u32(0).u32(t.timescale).u32(p.media_duration as u32);
    }
    w.u16(t.language).u16(0);
    make_full_box(b"mdhd", if v1 { 1 } else { 0 }, 0, &w.0)
}

fn hdlr(t: &Track) -> Vec<u8> {
    let mut w = W::new();
    w.u32(0).bytes(&t.handler).zeros(12);
    w.bytes(if t.is_video() { b"VideoHandler\0" as &[u8] } else { b"SoundHandler\0" });
    make_full_box(b"hdlr", 0, 0, &w.0)
}

/// Builds the `stbl` for one track. `chunk_offsets` / `chunk_counts` describe
/// this track's chunks in file order.
fn stbl(t: &Track, p: &Prepared, chunk_offsets: &[u64], chunk_counts: &[u32], co64: bool) -> Vec<u8> {
    let mut kids = vec![t.stsd.clone()];

    // stts (run-length encoded durations)
    let mut runs: Vec<(u32, u32)> = Vec::new();
    for s in &t.samples {
        match runs.last_mut() {
            Some((c, d)) if *d == s.duration => *c += 1,
            _ => runs.push((1, s.duration)),
        }
    }
    let mut w = W::new();
    w.u32(runs.len() as u32);
    for (c, d) in &runs {
        w.u32(*c).u32(*d);
    }
    kids.push(make_full_box(b"stts", 0, 0, &w.0));

    // ctts
    if p.needs_ctts {
        let mut runs: Vec<(u32, u32)> = Vec::new();
        for s in &t.samples {
            let off = (s.cto as i64 + p.cto_shift).clamp(0, u32::MAX as i64) as u32;
            match runs.last_mut() {
                Some((c, o)) if *o == off => *c += 1,
                _ => runs.push((1, off)),
            }
        }
        let mut w = W::new();
        w.u32(runs.len() as u32);
        for (c, o) in &runs {
            w.u32(*c).u32(*o);
        }
        kids.push(make_full_box(b"ctts", 0, 0, &w.0));
    }

    // stss (only when not every sample is a sync sample)
    if !p.all_sync {
        let sync: Vec<u32> =
            t.samples.iter().enumerate().filter(|(_, s)| s.sync).map(|(i, _)| i as u32 + 1).collect();
        let mut w = W::new();
        w.u32(sync.len() as u32);
        for i in sync {
            w.u32(i);
        }
        kids.push(make_full_box(b"stss", 0, 0, &w.0));
    }

    // stsc (run-length over chunk sizes)
    let mut w = W::new();
    let mut entries: Vec<(u32, u32)> = Vec::new();
    for (i, &n) in chunk_counts.iter().enumerate() {
        if entries.last().map(|e| e.1) != Some(n) {
            entries.push((i as u32 + 1, n));
        }
    }
    w.u32(entries.len() as u32);
    for (first, n) in entries {
        w.u32(first).u32(n).u32(1);
    }
    kids.push(make_full_box(b"stsc", 0, 0, &w.0));

    // stsz
    let mut w = W::new();
    let first = t.samples.first().map(|s| s.size).unwrap_or(0);
    if t.samples.iter().all(|s| s.size == first) {
        w.u32(first).u32(t.samples.len() as u32);
    } else {
        w.u32(0).u32(t.samples.len() as u32);
        for s in &t.samples {
            w.u32(s.size);
        }
    }
    kids.push(make_full_box(b"stsz", 0, 0, &w.0));

    // stco / co64
    let mut w = W::new();
    w.u32(chunk_offsets.len() as u32);
    if co64 {
        for &o in chunk_offsets {
            w.u64(o);
        }
        kids.push(make_full_box(b"co64", 0, 0, &w.0));
    } else {
        for &o in chunk_offsets {
            w.u32(o as u32);
        }
        kids.push(make_full_box(b"stco", 0, 0, &w.0));
    }
    make_container(b"stbl", &kids)
}

fn trak(t: &Track, track_id: u32, p: &Prepared, offs: &[u64], counts: &[u32], co64: bool) -> Vec<u8> {
    let media_header = if t.is_video() {
        make_full_box(b"vmhd", 0, 1, &[0u8; 8])
    } else {
        make_full_box(b"smhd", 0, 0, &[0u8; 4])
    };
    let dref = make_full_box(b"dref", 0, 0, &{
        let mut w = W::new();
        w.u32(1).bytes(&make_full_box(b"url ", 0, 1, &[]));
        w.0
    });
    let dinf = make_container(b"dinf", &[dref]);
    let minf = make_container(b"minf", &[media_header, dinf, stbl(t, p, offs, counts, co64)]);
    let mdia = make_container(b"mdia", &[mdhd(t, p), hdlr(t), minf]);
    make_container(b"trak", &[tkhd(t, track_id, p.track_duration), edts(p), mdia])
}

fn build_moov(tracks: &[&Track], preps: &[Prepared], offs: &[Vec<u64>], counts: &[Vec<u32>], co64: bool) -> Vec<u8> {
    let dur = preps.iter().map(|p| p.track_duration).max().unwrap_or(0);
    let mut kids = vec![mvhd(dur, tracks.len() as u32 + 1)];
    for (i, t) in tracks.iter().enumerate() {
        kids.push(trak(t, i as u32 + 1, &preps[i], &offs[i], &counts[i], co64));
    }
    make_container(b"moov", &kids)
}

/// Writes `inputs` (video first, then audio) to `out` as a faststart MP4.
pub fn write_mp4(inputs: &[Input], brand: Brand, out: &Path, progress: &mut dyn FnMut(f32)) -> Result<(), String> {
    let tracks: Vec<&Track> = inputs.iter().map(|i| i.track).collect();
    for t in &tracks {
        if t.samples.is_empty() {
            return Err(format!("track {} has no samples", t.track_id));
        }
    }
    let preps: Vec<Prepared> = tracks.iter().map(|t| prepare(t)).collect();
    let chunks = plan_chunks(&tracks);
    let total: u64 = chunks.iter().map(|c| c.bytes).sum();

    let ftyp = ftyp(brand);
    let mut counts: Vec<Vec<u32>> = vec![Vec::new(); tracks.len()];
    for c in &chunks {
        counts[c.track].push(c.count as u32);
    }

    // The moov size depends only on the offset width, so build once with
    // placeholder offsets, compute the real ones, then build for real.
    let compute_offsets = |data_start: u64| {
        let mut offs: Vec<Vec<u64>> = vec![Vec::new(); tracks.len()];
        let mut pos = data_start;
        for c in &chunks {
            offs[c.track].push(pos);
            pos += c.bytes;
        }
        offs
    };
    let force64 = FORCE_64BIT.load(std::sync::atomic::Ordering::Relaxed);
    let large_mdat = force64 || total + 8 > u32::MAX as u64;
    let mdat_header_len: u64 = if large_mdat { 16 } else { 8 };
    let mut co64 = force64;
    let (moov, data_start) = loop {
        let placeholder = compute_offsets(0);
        let moov_len = build_moov(&tracks, &preps, &placeholder, &counts, co64).len() as u64;
        let data_start = ftyp.len() as u64 + moov_len + mdat_header_len;
        let offs = compute_offsets(data_start);
        let max_off = offs.iter().flat_map(|o| o.iter()).copied().max().unwrap_or(0);
        if !co64 && max_off > u32::MAX as u64 {
            co64 = true;
            continue;
        }
        break (build_moov(&tracks, &preps, &offs, &counts, co64), data_start);
    };

    // Write to a temporary file next to the output, rename when complete.
    let tmp = {
        let mut s = out.as_os_str().to_owned();
        s.push(".part");
        std::path::PathBuf::from(s)
    };
    let result = (|| -> Result<(), String> {
        let file = File::create(&tmp).map_err(|e| format!("cannot create {}: {}", tmp.display(), e))?;
        let mut w = BufWriter::with_capacity(1 << 20, file);
        let werr = |e: std::io::Error| format!("write error: {}", e);
        w.write_all(&ftyp).map_err(werr)?;
        w.write_all(&moov).map_err(werr)?;
        if large_mdat {
            w.write_all(&1u32.to_be_bytes()).map_err(werr)?;
            w.write_all(b"mdat").map_err(werr)?;
            w.write_all(&(total + 16).to_be_bytes()).map_err(werr)?;
        } else {
            w.write_all(&((total + 8) as u32).to_be_bytes()).map_err(werr)?;
            w.write_all(b"mdat").map_err(werr)?;
        }
        debug_assert_eq!(ftyp.len() as u64 + moov.len() as u64 + mdat_header_len, data_start);

        // Stream-copy sample data.
        let mut srcs: Vec<(File, u64)> = Vec::new();
        for i in inputs {
            let f = File::open(i.path).map_err(|e| format!("cannot open {}: {}", i.path.display(), e))?;
            srcs.push((f, u64::MAX));
        }
        let mut buf = vec![0u8; 1 << 20];
        let mut done = 0u64;
        let mut last_report = -1.0f32;
        progress(0.0);
        for c in &chunks {
            let t = tracks[c.track];
            let (src, cur) = &mut srcs[c.track];
            // Coalesce samples that are contiguous in the source file.
            let mut i = c.first;
            let end = c.first + c.count;
            while i < end {
                let start = t.samples[i].offset;
                let mut len = t.samples[i].size as u64;
                i += 1;
                while i < end && t.samples[i].offset == start + len {
                    len += t.samples[i].size as u64;
                    i += 1;
                }
                if *cur != start {
                    src.seek(SeekFrom::Start(start)).map_err(|e| format!("seek error: {}", e))?;
                }
                let mut left = len;
                while left > 0 {
                    let n = left.min(buf.len() as u64) as usize;
                    src.read_exact(&mut buf[..n]).map_err(|e| format!("read error (source changed or truncated?): {}", e))?;
                    w.write_all(&buf[..n]).map_err(werr)?;
                    left -= n as u64;
                    done += n as u64;
                    let p = if total > 0 { done as f32 / total as f32 } else { 1.0 };
                    if p - last_report >= 0.005 {
                        last_report = p;
                        progress(p.min(0.999));
                    }
                }
                *cur = start + len;
            }
        }
        let file = w.into_inner().map_err(|e| format!("write error: {}", e.error()))?;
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
