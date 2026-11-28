//! Our own MP4 / fragmented-MP4 demuxer.
//!
//! It reads only metadata (`moov`, `moof`) into memory; media data (`mdat`)
//! is skipped with seeks, so multi-GB files are cheap to index. The result is
//! a flat per-sample table (file offset, size, duration, composition offset,
//! sync flag) for each track, regardless of whether the source was a regular
//! MP4 (sample tables in `stbl`) or a fragmented DASH file (`moof`/`trun`).

use crate::bmff::{children, find, fourcc, Reader};
use std::collections::HashMap;
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;

/// Upper bound for metadata boxes we load into memory (protects against
/// absurd sizes in corrupt files).
const MAX_META_BOX: u64 = 512 * 1024 * 1024;
/// Upper bound for the number of samples in one track (~ 46 h at 60 fps).
const MAX_SAMPLES: usize = 10_000_000;

#[derive(Clone, Copy, Debug)]
pub struct Sample {
    /// Absolute byte offset of the sample data in the source file.
    pub offset: u64,
    pub size: u32,
    /// Decode duration in media timescale units.
    pub duration: u32,
    /// Composition (presentation) offset, may be negative (trun v1).
    pub cto: i32,
    pub sync: bool,
}

#[derive(Clone, Debug)]
pub struct Track {
    pub track_id: u32,
    pub handler: [u8; 4],
    pub timescale: u32,
    /// Packed ISO-639-2 language code from `mdhd`.
    pub language: u16,
    /// tkhd width/height (16.16 fixed point), 0 if absent.
    pub tkhd_width: u32,
    pub tkhd_height: u32,
    /// The complete original `stsd` box (header included), copied unchanged.
    pub stsd: Vec<u8>,
    /// media_time of the first non-empty edit (media timescale), if any.
    pub edit_media_time: Option<i64>,
    /// Duration of that edit in movie timescale, if non-zero.
    pub edit_duration: Option<u64>,
    pub samples: Vec<Sample>,
    /// Decode time the next fragment sample would get (fragment bookkeeping).
    next_dts: u64,
    have_dts: bool,
}

impl Track {
    pub fn is_video(&self) -> bool {
        &self.handler == b"vide"
    }
    pub fn is_audio(&self) -> bool {
        &self.handler == b"soun"
    }
    /// Sum of all sample durations (media timescale).
    pub fn media_duration(&self) -> u64 {
        self.samples.iter().map(|s| s.duration as u64).sum()
    }
}

#[allow(dead_code)]
pub struct MediaFile {
    pub movie_timescale: u32,
    pub tracks: Vec<Track>,
    pub file_len: u64,
    pub fragmented: bool,
}

#[derive(Clone, Copy, Default)]
struct Trex {
    duration: u32,
    size: u32,
    flags: u32,
}

/// Parses `path` and returns its track/sample index.
pub fn parse_file(path: &Path) -> Result<MediaFile, String> {
    let mut f = File::open(path).map_err(|e| format!("cannot open {}: {}", path.display(), e))?;
    let file_len = f
        .metadata()
        .map_err(|e| format!("cannot stat {}: {}", path.display(), e))?
        .len();
    let ctx = |e: std::io::Error| format!("read error in {}: {}", path.display(), e);

    let mut pos = 0u64;
    let mut moov: Option<Vec<u8>> = None;
    let mut moofs: Vec<(u64, u64, u64)> = Vec::new(); // (box start, header len, size)
    let mut saw_ftyp = false;

    while pos + 8 <= file_len {
        f.seek(SeekFrom::Start(pos)).map_err(ctx)?;
        let mut h = [0u8; 8];
        f.read_exact(&mut h).map_err(ctx)?;
        let size32 = u32::from_be_bytes([h[0], h[1], h[2], h[3]]) as u64;
        let typ = [h[4], h[5], h[6], h[7]];
        let (mut size, header) = match size32 {
            0 => (file_len - pos, 8u64),
            1 => {
                let mut b = [0u8; 8];
                f.read_exact(&mut b).map_err(ctx)?;
                (u64::from_be_bytes(b), 16u64)
            }
            s => (s, 8u64),
        };
        if pos == 0 && !matches!(&typ, b"ftyp" | b"styp" | b"moov" | b"free" | b"skip" | b"mdat" | b"wide") {
            return Err(format!("{} is not an MP4/M4A file", path.display()));
        }
        if &typ == b"ftyp" {
            saw_ftyp = true;
        }
        if size < header {
            return Err(format!("corrupt '{}' box at offset {}", fourcc(&typ), pos));
        }
        if pos + size > file_len {
            if &typ == b"mdat" {
                // A truncated last mdat; samples pointing past EOF are
                // rejected below.
                size = file_len - pos;
            } else {
                return Err(format!(
                    "{} is truncated ('{}' box at offset {} runs past end of file)",
                    path.display(),
                    fourcc(&typ),
                    pos
                ));
            }
        }
        match &typ {
            b"moov" => {
                if size > MAX_META_BOX {
                    return Err("moov box is unreasonably large".into());
                }
                let mut buf = vec![0u8; (size - header) as usize];
                f.read_exact(&mut buf).map_err(ctx)?;
                moov = Some(buf);
            }
            b"moof" => moofs.push((pos, header, size)),
            _ => {}
        }
        pos += size;
    }
    let _ = saw_ftyp;

    let moov = moov.ok_or_else(|| format!("{} has no 'moov' box (not a complete MP4)", path.display()))?;
    let (movie_timescale, mut tracks, trex) = parse_moov(&moov)?;

    // Fragments.
    for (mpos, header, size) in &moofs {
        if *size > MAX_META_BOX {
            return Err("moof box is unreasonably large".into());
        }
        f.seek(SeekFrom::Start(mpos + header)).map_err(ctx)?;
        let mut buf = vec![0u8; (size - header) as usize];
        f.read_exact(&mut buf).map_err(ctx)?;
        parse_moof(*mpos, &buf, &mut tracks, &trex)?;
    }

    for t in &tracks {
        if let Some(s) = t.samples.iter().find(|s| s.offset.saturating_add(s.size as u64) > file_len) {
            return Err(format!(
                "{}: track {} has sample data at offset {} beyond end of file (incomplete download?)",
                path.display(),
                t.track_id,
                s.offset
            ));
        }
    }

    Ok(MediaFile { movie_timescale, tracks, file_len, fragmented: !moofs.is_empty() })
}

fn parse_moov(moov: &[u8]) -> Result<(u32, Vec<Track>, HashMap<u32, Trex>), String> {
    let mut movie_timescale = 1000;
    let mut tracks = Vec::new();
    let mut trex = HashMap::new();
    for b in children(moov) {
        let b = b?;
        match &b.typ {
            b"mvhd" => {
                let mut r = Reader::new(b.payload);
                let (v, _) = r.full_header()?;
                r.skip(if v == 1 { 16 } else { 8 })?;
                movie_timescale = r.u32()?.max(1);
            }
            b"trak" => {
                if let Some(t) = parse_trak(b.payload)? {
                    tracks.push(t);
                }
            }
            b"mvex" => {
                for c in children(b.payload) {
                    let c = c?;
                    if &c.typ == b"trex" {
                        let mut r = Reader::new(c.payload);
                        r.full_header()?;
                        let id = r.u32()?;
                        let _sdi = r.u32()?;
                        let duration = r.u32()?;
                        let size = r.u32()?;
                        let flags = r.u32()?;
                        trex.insert(id, Trex { duration, size, flags });
                    }
                }
            }
            _ => {}
        }
    }
    Ok((movie_timescale, tracks, trex))
}

fn parse_trak(trak: &[u8]) -> Result<Option<Track>, String> {
    let mut t = Track {
        track_id: 0,
        handler: [0; 4],
        timescale: 0,
        language: 0x55C4, // "und"
        tkhd_width: 0,
        tkhd_height: 0,
        stsd: Vec::new(),
        edit_media_time: None,
        edit_duration: None,
        samples: Vec::new(),
        next_dts: 0,
        have_dts: false,
    };

    if let Some(tkhd) = find(trak, b"tkhd")? {
        let mut r = Reader::new(tkhd.payload);
        let (v, _) = r.full_header()?;
        r.skip(if v == 1 { 16 } else { 8 })?;
        t.track_id = r.u32()?;
        r.skip(4)?;
        r.skip(if v == 1 { 8 } else { 4 })?;
        r.skip(8 + 2 + 2 + 2 + 2 + 36)?;
        t.tkhd_width = r.u32()?;
        t.tkhd_height = r.u32()?;
    }

    if let Some(edts) = find(trak, b"edts")? {
        if let Some(elst) = find(edts.payload, b"elst")? {
            let mut r = Reader::new(elst.payload);
            let (v, _) = r.full_header()?;
            let n = r.u32()?;
            for _ in 0..n {
                let (dur, mt) = if v == 1 { (r.u64()?, r.i64()?) } else { (r.u32()? as u64, r.i32()? as i64) };
                r.skip(4)?;
                if mt >= 0 {
                    t.edit_media_time = Some(mt);
                    t.edit_duration = if dur > 0 { Some(dur) } else { None };
                    break;
                }
            }
        }
    }

    let mdia = match find(trak, b"mdia")? {
        Some(m) => m,
        None => return Ok(None),
    };
    if let Some(mdhd) = find(mdia.payload, b"mdhd")? {
        let mut r = Reader::new(mdhd.payload);
        let (v, _) = r.full_header()?;
        r.skip(if v == 1 { 16 } else { 8 })?;
        t.timescale = r.u32()?;
        r.skip(if v == 1 { 8 } else { 4 })?;
        t.language = r.u16()?;
    }
    if let Some(hdlr) = find(mdia.payload, b"hdlr")? {
        let mut r = Reader::new(hdlr.payload);
        r.full_header()?;
        r.skip(4)?;
        let h = r.bytes(4)?;
        t.handler.copy_from_slice(h);
    }
    if t.timescale == 0 {
        return Err(format!("track {} has no valid timescale", t.track_id));
    }
    let stbl = find(mdia.payload, b"minf")?
        .map(|m| find(m.payload, b"stbl"))
        .transpose()?
        .flatten();
    let stbl = match stbl {
        Some(s) => s,
        None => return Ok(None),
    };
    if let Some(stsd) = find(stbl.payload, b"stsd")? {
        t.stsd = stsd.full.to_vec();
    } else {
        return Err(format!("track {} has no sample description (stsd)", t.track_id));
    }
    t.samples = parse_stbl(stbl.payload)?;
    if !t.samples.is_empty() {
        t.next_dts = t.media_duration();
        t.have_dts = true;
    }
    Ok(Some(t))
}

/// Expands classic (non-fragmented) sample tables into per-sample entries.
fn parse_stbl(stbl: &[u8]) -> Result<Vec<Sample>, String> {
    // Sample sizes.
    let mut sizes: Vec<u32> = Vec::new();
    if let Some(stsz) = find(stbl, b"stsz")? {
        let mut r = Reader::new(stsz.payload);
        r.full_header()?;
        let fixed = r.u32()?;
        let count = r.u32()? as usize;
        if count > MAX_SAMPLES {
            return Err("too many samples".into());
        }
        if fixed != 0 {
            sizes = vec![fixed; count];
        } else {
            if r.remaining() < count * 4 {
                return Err("stsz table truncated".into());
            }
            sizes.reserve(count);
            for _ in 0..count {
                sizes.push(r.u32()?);
            }
        }
    } else if let Some(stz2) = find(stbl, b"stz2")? {
        let mut r = Reader::new(stz2.payload);
        r.full_header()?;
        r.skip(3)?;
        let field = r.u8()?;
        let count = r.u32()? as usize;
        if count > MAX_SAMPLES {
            return Err("too many samples".into());
        }
        let mut i = 0;
        while i < count {
            match field {
                4 => {
                    let b = r.u8()?;
                    sizes.push((b >> 4) as u32);
                    if i + 1 < count {
                        sizes.push((b & 15) as u32);
                    }
                    i += 2;
                }
                8 => {
                    sizes.push(r.u8()? as u32);
                    i += 1;
                }
                16 => {
                    sizes.push(r.u16()? as u32);
                    i += 1;
                }
                _ => return Err("invalid stz2 field size".into()),
            }
        }
    }
    let n = sizes.len();
    if n == 0 {
        return Ok(Vec::new());
    }

    // Chunk offsets.
    let mut chunk_offsets: Vec<u64> = Vec::new();
    if let Some(stco) = find(stbl, b"stco")? {
        let mut r = Reader::new(stco.payload);
        r.full_header()?;
        let c = r.u32()? as usize;
        if r.remaining() < c * 4 {
            return Err("stco table truncated".into());
        }
        for _ in 0..c {
            chunk_offsets.push(r.u32()? as u64);
        }
    } else if let Some(co64) = find(stbl, b"co64")? {
        let mut r = Reader::new(co64.payload);
        r.full_header()?;
        let c = r.u32()? as usize;
        if r.remaining() < c * 8 {
            return Err("co64 table truncated".into());
        }
        for _ in 0..c {
            chunk_offsets.push(r.u64()?);
        }
    } else {
        return Err("sample table has no chunk offsets".into());
    }

    // Sample-to-chunk.
    let stsc = find(stbl, b"stsc")?.ok_or("sample table has no stsc")?;
    let mut r = Reader::new(stsc.payload);
    r.full_header()?;
    let ec = r.u32()? as usize;
    let mut stsc_entries = Vec::with_capacity(ec.min(1 << 20));
    for _ in 0..ec {
        let first = r.u32()?;
        let per = r.u32()?;
        r.u32()?;
        stsc_entries.push((first, per));
    }

    let mut samples = Vec::with_capacity(n);
    let mut si = 0usize;
    let mut ei = 0usize; // current stsc entry
    for (ci, &coff) in chunk_offsets.iter().enumerate() {
        let chunk_no = ci as u32 + 1;
        // Advance to the last entry whose first_chunk <= chunk_no.
        while ei + 1 < stsc_entries.len() && stsc_entries[ei + 1].0 <= chunk_no {
            ei += 1;
        }
        let per = match stsc_entries.get(ei) {
            Some(&(first, per)) if first <= chunk_no => per,
            _ => 0,
        };
        let mut off = coff;
        for _ in 0..per {
            if si >= n {
                break;
            }
            samples.push(Sample { offset: off, size: sizes[si], duration: 0, cto: 0, sync: true });
            off += sizes[si] as u64;
            si += 1;
        }
    }
    if samples.len() != n {
        return Err(format!("sample table inconsistent: {} sizes but {} samples in chunks", n, samples.len()));
    }

    // Durations.
    if let Some(stts) = find(stbl, b"stts")? {
        let mut r = Reader::new(stts.payload);
        r.full_header()?;
        let ec = r.u32()?;
        let mut i = 0usize;
        for _ in 0..ec {
            let count = r.u32()?;
            let delta = r.u32()?;
            for _ in 0..count {
                if i < n {
                    samples[i].duration = delta;
                }
                i += 1;
            }
        }
    }
    // Composition offsets.
    if let Some(ctts) = find(stbl, b"ctts")? {
        let mut r = Reader::new(ctts.payload);
        r.full_header()?;
        let ec = r.u32()?;
        let mut i = 0usize;
        for _ in 0..ec {
            let count = r.u32()?;
            let off = r.i32()?;
            for _ in 0..count {
                if i < n {
                    samples[i].cto = off;
                }
                i += 1;
            }
        }
    }
    // Sync samples (absent table => every sample is a sync sample).
    if let Some(stss) = find(stbl, b"stss")? {
        let mut r = Reader::new(stss.payload);
        r.full_header()?;
        let ec = r.u32()?;
        for s in samples.iter_mut() {
            s.sync = false;
        }
        for _ in 0..ec {
            let idx = r.u32()? as usize;
            if idx >= 1 && idx <= n {
                samples[idx - 1].sync = true;
            }
        }
    }
    Ok(samples)
}

/// Parses one `moof` box (payload `moof`, located at file offset `moof_pos`)
/// and appends its samples to the matching tracks.
fn parse_moof(moof_pos: u64, moof: &[u8], tracks: &mut [Track], trex: &HashMap<u32, Trex>) -> Result<(), String> {
    // End of the previous traf's data; used as base when neither an explicit
    // base offset nor default-base-is-moof is given.
    let mut prev_data_end: Option<u64> = None;

    for traf in children(moof) {
        let traf = traf?;
        if &traf.typ != b"traf" {
            continue;
        }
        let tfhd = find(traf.payload, b"tfhd")?.ok_or("traf without tfhd")?;
        let mut r = Reader::new(tfhd.payload);
        let (_, tf_flags) = r.full_header()?;
        let track_id = r.u32()?;
        let base_data_offset = if tf_flags & 0x01 != 0 { Some(r.u64()?) } else { None };
        if tf_flags & 0x02 != 0 {
            r.u32()?; // sample description index (we keep one stsd)
        }
        let td = trex.get(&track_id).copied().unwrap_or_default();
        let def_dur = if tf_flags & 0x08 != 0 { r.u32()? } else { td.duration };
        let def_size = if tf_flags & 0x10 != 0 { r.u32()? } else { td.size };
        let def_flags = if tf_flags & 0x20 != 0 { r.u32()? } else { td.flags };

        let track = match tracks.iter_mut().find(|t| t.track_id == track_id) {
            Some(t) => t,
            None => continue, // fragment of a track we don't know; ignore
        };

        let base = match base_data_offset {
            Some(b) => b,
            None if tf_flags & 0x20000 != 0 => moof_pos,
            None => prev_data_end.unwrap_or(moof_pos),
        };

        // Decode time of the fragment.
        if let Some(tfdt) = find(traf.payload, b"tfdt")? {
            let mut r = Reader::new(tfdt.payload);
            let (v, _) = r.full_header()?;
            let bmdt = if v == 1 { r.u64()? } else { r.u32()? as u64 };
            if track.have_dts && bmdt > track.next_dts {
                // Gap between fragments: stretch the previous sample so the
                // timeline (and A/V sync) is preserved.
                let gap = bmdt - track.next_dts;
                if let Some(last) = track.samples.last_mut() {
                    if gap < u32::MAX as u64 - last.duration as u64 {
                        last.duration += gap as u32;
                    }
                }
            }
            if !track.have_dts || bmdt > track.next_dts {
                track.next_dts = bmdt;
            }
            track.have_dts = true;
        }

        let mut cursor = base;
        for trun in children(traf.payload) {
            let trun = trun?;
            if &trun.typ != b"trun" {
                continue;
            }
            let mut r = Reader::new(trun.payload);
            let (version, flags) = r.full_header()?;
            let count = r.u32()? as usize;
            if track.samples.len() + count > MAX_SAMPLES {
                return Err("too many samples".into());
            }
            if flags & 0x01 != 0 {
                let off = r.i32()? as i64;
                cursor = (base as i64 + off).max(0) as u64;
            }
            let first_flags = if flags & 0x04 != 0 { Some(r.u32()?) } else { None };
            let per_sample = [(flags & 0x100) != 0, (flags & 0x200) != 0, (flags & 0x400) != 0, (flags & 0x800) != 0]
                .iter()
                .filter(|b| **b)
                .count()
                * 4;
            if r.remaining() < per_sample * count {
                return Err("trun box truncated".into());
            }
            track.samples.reserve(count);
            for i in 0..count {
                let duration = if flags & 0x100 != 0 { r.u32()? } else { def_dur };
                let size = if flags & 0x200 != 0 { r.u32()? } else { def_size };
                let mut sflags = if flags & 0x400 != 0 { r.u32()? } else { def_flags };
                if i == 0 {
                    if let Some(ff) = first_flags {
                        sflags = ff;
                    }
                }
                let cto = if flags & 0x800 != 0 {
                    let raw = r.u32()?;
                    if version == 0 {
                        // Unsigned in v0; clamp absurd values.
                        raw.min(i32::MAX as u32) as i32
                    } else {
                        raw as i32
                    }
                } else {
                    0
                };
                // sample_is_non_sync_sample is bit 16.
                let sync = sflags & 0x0001_0000 == 0;
                track.samples.push(Sample { offset: cursor, size, duration, cto, sync });
                cursor += size as u64;
                track.next_dts += duration as u64;
            }
            track.have_dts = true;
        }
        prev_data_end = Some(cursor);
    }
    Ok(())
}

/// Picks the first track with the given handler ("vide" / "soun").
pub fn take_track(mf: MediaFile, handler: &[u8; 4]) -> Option<Track> {
    mf.tracks.into_iter().find(|t| &t.handler == handler && !t.samples.is_empty())
}

// ---------------------------------------------------------------------------
// Sample-entry helpers
// ---------------------------------------------------------------------------

/// Returns the first sample entry inside an `stsd` box: (type, entry bytes
/// after the 8-byte entry header).
pub fn first_sample_entry(stsd_box: &[u8]) -> Result<([u8; 4], &[u8]), String> {
    let mut r = Reader::new(stsd_box);
    r.skip(8)?; // box header
    r.full_header()?;
    let n = r.u32()?;
    if n == 0 {
        return Err("empty sample description".into());
    }
    let rest = &stsd_box[r.pos()..];
    let first = children(rest).next().ok_or("empty sample description")??;
    Ok((first.typ, first.payload))
}

/// Width/height (pixels) from a visual sample entry.
pub fn visual_size(stsd_box: &[u8]) -> Option<(u16, u16)> {
    let (_, e) = first_sample_entry(stsd_box).ok()?;
    let mut r = Reader::new(e);
    r.skip(6 + 2 + 16).ok()?;
    Some((r.u16().ok()?, r.u16().ok()?))
}

/// AAC configuration extracted from an `mp4a` sample entry.
pub struct AacConfig {
    /// Raw AudioSpecificConfig (DecoderSpecificInfo) bytes.
    pub asc: Vec<u8>,
    pub object_type: u8,
    pub sample_rate: u32,
    pub channels: u8,
}

/// Parses the `esds` of an `mp4a` sample entry.
pub fn aac_config(stsd_box: &[u8]) -> Result<AacConfig, String> {
    let (typ, e) = first_sample_entry(stsd_box)?;
    if &typ != b"mp4a" {
        return Err(format!("audio codec '{}' is not AAC (mp4a)", fourcc(&typ)));
    }
    let mut r = Reader::new(e);
    r.skip(6 + 2)?;
    let qt_version = r.u16()?;
    r.skip(2 + 4)?;
    let entry_channels = r.u16()?;
    r.skip(2 + 2 + 2)?;
    let entry_rate = r.u32()? >> 16;
    match qt_version {
        1 => r.skip(16)?,
        2 => r.skip(36)?,
        _ => {}
    }
    let boxes = &e[r.pos()..];
    let mut esds = find(boxes, b"esds")?;
    if esds.is_none() {
        // QuickTime style: esds nested in a 'wave' box.
        if let Some(w) = find(boxes, b"wave")? {
            esds = find(w.payload, b"esds")?;
        }
    }
    let esds = esds.ok_or("mp4a entry has no esds box")?;
    let mut r = Reader::new(esds.payload);
    r.full_header()?;
    let mut asc: Option<Vec<u8>> = None;
    let mut oti = 0u8;
    // Walk descriptors: ES_Descriptor(3) > DecoderConfig(4) > DecSpecificInfo(5)
    fn read_len(r: &mut Reader) -> Result<usize, String> {
        let mut len = 0usize;
        for _ in 0..4 {
            let b = r.u8()?;
            len = (len << 7) | (b & 0x7f) as usize;
            if b & 0x80 == 0 {
                break;
            }
        }
        Ok(len)
    }
    while r.remaining() > 2 && asc.is_none() {
        let tag = r.u8()?;
        let len = read_len(&mut r)?;
        match tag {
            3 => {
                r.skip(2)?;
                let fl = r.u8()?;
                if fl & 0x80 != 0 {
                    r.skip(2)?;
                }
                if fl & 0x40 != 0 {
                    let l = r.u8()? as usize;
                    r.skip(l)?;
                }
                if fl & 0x20 != 0 {
                    r.skip(2)?;
                }
            }
            4 => {
                oti = r.u8()?;
                r.skip(1 + 3 + 4 + 4)?;
            }
            5 => asc = Some(r.bytes(len)?.to_vec()),
            _ => r.skip(len)?,
        }
    }
    if oti != 0 && oti != 0x40 && oti != 0x66 && oti != 0x67 && oti != 0x68 {
        return Err(format!("audio is not AAC (object type indication 0x{:02x})", oti));
    }
    let asc = asc.ok_or("esds has no AudioSpecificConfig")?;

    // Parse the start of the AudioSpecificConfig.
    let mut bits = BitReader { data: &asc, pos: 0 };
    let mut aot = bits.read(5)? as u8;
    if aot == 31 {
        aot = 32 + bits.read(6)? as u8;
    }
    const RATES: [u32; 13] = [96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350];
    let fi = bits.read(4)? as usize;
    let sample_rate = if fi == 15 { bits.read(24)? } else { *RATES.get(fi).unwrap_or(&entry_rate) };
    let cc = bits.read(4)? as u8;
    let channels = match cc {
        0 => entry_channels.min(8) as u8,
        7 => 8,
        c if c <= 6 => c,
        _ => entry_channels.min(8) as u8,
    };
    Ok(AacConfig { asc, object_type: aot, sample_rate, channels })
}

struct BitReader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl BitReader<'_> {
    fn read(&mut self, n: u32) -> Result<u32, String> {
        let mut v = 0u32;
        for _ in 0..n {
            let byte = *self.data.get(self.pos / 8).ok_or("AudioSpecificConfig too short")?;
            let bit = (byte >> (7 - (self.pos % 8))) & 1;
            v = (v << 1) | bit as u32;
            self.pos += 1;
        }
        Ok(v)
    }
}
