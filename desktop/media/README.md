# nexa_media

Media helpers for the NexaTube desktop app (Tauri). No ffmpeg, no external programs, and no system libraries.

| Function | What it does |
|---|---|
| `merge_dash_mp4(video, audio, out, progress)` | YouTube DASH video-only MP4 + audio-only M4A (fragmented, byte-for-byte as downloaded) → one regular faststart MP4 (moov before mdat, video = track 1, audio = track 2, ~1 s interleaved chunks). |
| `remux_audio_m4a(input, out)` | Fragmented DASH audio M4A → normal M4A (`ftyp M4A `, moov before mdat). |
| `m4a_to_mp3(input, out, kbps, title, artist, progress)` | AAC-LC M4A (fragmented or plain) → CBR MP3 (stereo, 32/44.1/48 kHz kept), ID3v2.3 title/artist (UTF-16, so Bengali works), LAME Info tag. |

All functions return `Result<(), String>`. Output is written to `<out>.part` first and renamed on success. A failed run removes the partial file.

## Layout
- `src/bmff.rs`: bounds-checked box reader and writer helpers
- `src/demux.rs`: our own MP4/fMP4 indexer (moov + moof/traf/tfhd/tfdt/trun, or stbl). It holds only metadata in memory and skips mdat with seeks.
- `src/mux.rs`: the faststart MP4 writer. It builds stts, ctts, stss, stsc, stsz and stco/co64 plus the edit list, stream-copies sample data in 1 MiB blocks and coalesces contiguous samples.
- `src/mp3.rs`: Symphonia AAC decoder fed directly with our demuxed packets, then LAME
- `src/id3.rs`: ID3v2.3 writer
- `examples/cli.rs`: a manual test tool (`cargo run --release --example cli -- merge v.mp4 a.m4a out.mp4`)
- `tests/integration.rs`: ffmpeg-generated fixtures checked with ffprobe and ffmpeg. These tests are skipped if ffmpeg is missing.

## Build and test
```
cargo test --release
```
Dependencies:
- `symphonia` 0.5.5 (MPL-2.0, pure Rust, AAC feature only)
- `mp3lame-encoder` 0.3.0 / `mp3lame-sys` 0.2.0 (LGPL-3.0). This bundles the LAME 4.0 C sources and compiles them statically through `cc`. Upstream CI runs on windows-latest (MSVC), macos-latest and ubuntu.

## Licence note
LAME is LGPL, and it is statically linked here. For a closed-source or differently licensed app, the LGPL requires that users can relink the app with a modified LAME, for example by providing object files or the app's source. If that is a problem, `mp3` is the only module that depends on LAME.
