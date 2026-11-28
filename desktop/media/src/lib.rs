//! # nexa_media
//!
//! Media helpers for the NexaTube desktop app, with no external programs and
//! no system libraries:
//!
//! * [`merge_dash_mp4`] — merge a YouTube DASH video-only MP4 and audio-only
//!   M4A (fragmented MP4, as downloaded) into one regular "faststart" MP4.
//! * [`remux_audio_m4a`] — rewrite a fragmented DASH audio M4A into a normal
//!   (non-fragmented, faststart) M4A.
//! * [`m4a_to_mp3`] — decode AAC-LC from an M4A and encode a CBR MP3 with an
//!   ID3v2 title/artist tag.
//!
//! All sample data is stream-copied/streamed; only metadata is held in RAM,
//! so multi-GB inputs are fine. Errors are returned as human-readable
//! `String`s; malformed input never panics.

mod bmff;
mod demux;
mod id3;
mod mp3;
mod mux;

use std::path::Path;

/// Merges a DASH video-only MP4 (`video`) and audio-only M4A (`audio`) into
/// one non-fragmented MP4 at `out` with `moov` before `mdat`.
///
/// * Video becomes track 1, audio track 2; sample descriptions (avcC, esds,
///   …) are copied unchanged, so any codec that MP4 can carry works (H.264,
///   AV1, VP9-in-MP4, AAC, …).
/// * Inputs may also be regular (non-fragmented) MP4 files; the first video
///   track of `video` and the first audio track of `audio` are used.
/// * `progress` receives values from 0.0 to 1.0.
///
/// The output is first written to `<out>.part` and renamed on success.
pub fn merge_dash_mp4(video: &Path, audio: &Path, out: &Path, progress: &mut dyn FnMut(f32)) -> Result<(), String> {
    let v = demux::parse_file(video)?;
    let vt = demux::take_track(v, b"vide").ok_or_else(|| format!("{} has no video track", video.display()))?;
    let a = demux::parse_file(audio)?;
    let at = demux::take_track(a, b"soun").ok_or_else(|| format!("{} has no audio track", audio.display()))?;
    mux::write_mp4(
        &[mux::Input { track: &vt, path: video }, mux::Input { track: &at, path: audio }],
        mux::Brand::Mp4,
        out,
        progress,
    )
}

/// Rewrites an audio M4A (typically a fragmented YouTube DASH file, itag 140)
/// into a normal non-fragmented M4A (`ftyp M4A `, `moov` before `mdat`).
/// Plain M4A input is accepted too (it is simply rewritten).
pub fn remux_audio_m4a(input: &Path, out: &Path) -> Result<(), String> {
    let mf = demux::parse_file(input)?;
    let t = demux::take_track(mf, b"soun").ok_or_else(|| format!("{} has no audio track", input.display()))?;
    mux::write_mp4(&[mux::Input { track: &t, path: input }], mux::Brand::M4a, out, &mut |_| {})
}

/// Converts the AAC-LC audio of an M4A (fragmented DASH or plain) to a CBR
/// MP3 at `out`.
///
/// * `kbps` is rounded to the nearest legal MP3 bitrate (e.g. 128/192/256/320).
/// * Output is stereo (mono input is duplicated; only the first two channels
///   of multichannel input are used); 32/44.1/48 kHz sample rates are kept.
/// * If `title`/`artist` are given an ID3v2.3 tag (UTF-16 text) is written.
/// * Encoder priming / padding from the source edit list is removed and a
///   LAME "Info" tag is written for exact duration and gapless playback.
pub fn m4a_to_mp3(
    input: &Path,
    out: &Path,
    kbps: u32,
    title: Option<&str>,
    artist: Option<&str>,
    progress: &mut dyn FnMut(f32),
) -> Result<(), String> {
    mp3::convert(input, out, kbps, title, artist, progress)
}

/// Testing aid only: forces the 64-bit (co64 + 64-bit mdat size) layout that
/// is normally used only for outputs larger than 4 GiB.
#[doc(hidden)]
pub fn __force_64bit_layout(on: bool) {
    mux::FORCE_64BIT.store(on, std::sync::atomic::Ordering::Relaxed);
}
