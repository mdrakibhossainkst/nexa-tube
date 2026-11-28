//! Integration tests. They generate DASH-style fragmented inputs with ffmpeg
//! and verify outputs with ffprobe / ffmpeg. ffmpeg is used ONLY here, never
//! by the library. If ffmpeg/ffprobe are missing, tests print a message and
//! pass without checking.

use std::path::{Path, PathBuf};
use std::process::Command;

fn have_ffmpeg() -> bool {
    let ok = |c: &str| Command::new(c).arg("-version").output().map(|o| o.status.success()).unwrap_or(false);
    if ok("ffmpeg") && ok("ffprobe") {
        true
    } else {
        eprintln!("SKIPPED: ffmpeg/ffprobe not found in PATH");
        false
    }
}

fn workdir(name: &str) -> PathBuf {
    let d = std::env::temp_dir().join(format!("nexa_media_test_{}_{}", name, std::process::id()));
    let _ = std::fs::remove_dir_all(&d);
    std::fs::create_dir_all(&d).expect("create temp dir");
    d
}

fn ffmpeg(args: &[&str]) {
    let o = Command::new("ffmpeg").args(["-y", "-v", "error"]).args(args).output().expect("run ffmpeg");
    assert!(o.status.success(), "ffmpeg failed: {}", String::from_utf8_lossy(&o.stderr));
}

fn s(p: &Path) -> &str {
    p.to_str().expect("utf8 path")
}

/// DASH-like fragmented video: ~1 s fragments, sidx, default-base-is-moof.
fn gen_frag_video(out: &Path, secs: u32, size: &str, extra: &[&str]) {
    let t = secs.to_string();
    let src = format!("testsrc2=size={}:rate=30", size);
    let mut a = vec!["-f", "lavfi", "-i", &src, "-t", &t, "-c:v", "libx264", "-pix_fmt", "yuv420p", "-g", "30"];
    a.extend_from_slice(extra);
    a.extend_from_slice(&["-an", "-movflags", "+frag_keyframe+empty_moov+default_base_moof+global_sidx", s(out)]);
    ffmpeg(&a);
}

/// DASH-like fragmented AAC-LC audio with ~1 s fragments.
fn gen_frag_audio(out: &Path, secs: u32) {
    let t = secs.to_string();
    ffmpeg(&[
        "-f", "lavfi", "-i", "sine=f=440:sample_rate=44100", "-ac", "2", "-t", &t, "-c:a", "aac", "-b:a", "128k",
        "-frag_duration", "1000000", "-movflags", "+empty_moov+default_base_moof+global_sidx", s(out),
    ]);
}

/// Top-level box types of a file, in order.
fn top_boxes(p: &Path) -> Vec<String> {
    let data = std::fs::read(p).expect("read output");
    let mut v = Vec::new();
    let mut pos = 0usize;
    while pos + 8 <= data.len() {
        let mut size = u32::from_be_bytes(data[pos..pos + 4].try_into().unwrap()) as u64;
        let typ = String::from_utf8_lossy(&data[pos + 4..pos + 8]).to_string();
        if size == 1 {
            size = u64::from_be_bytes(data[pos + 8..pos + 16].try_into().unwrap());
        } else if size == 0 {
            size = (data.len() - pos) as u64;
        }
        v.push(typ);
        if size < 8 {
            break;
        }
        pos += size as usize;
    }
    v
}

fn count_boxes(p: &Path, typ: &[u8; 4]) -> usize {
    let data = std::fs::read(p).expect("read");
    data.windows(4).filter(|w| w == typ).count()
}

/// Returns ffprobe "key=value" lines for streams + format.
fn probe(p: &Path) -> String {
    let o = Command::new("ffprobe")
        .args([
            "-v", "error", "-show_entries",
            "stream=index,codec_name,codec_type,start_time,duration,nb_frames,bit_rate,sample_rate,channels,width,height:format=format_name,duration,bit_rate:format_tags=title,artist",
            "-of", "default=noprint_wrappers=1", s(p),
        ])
        .output()
        .expect("run ffprobe");
    assert!(o.status.success(), "ffprobe failed: {}", String::from_utf8_lossy(&o.stderr));
    assert!(o.stderr.is_empty(), "ffprobe reported errors: {}", String::from_utf8_lossy(&o.stderr));
    String::from_utf8_lossy(&o.stdout).to_string()
}

/// Values of `key=` in ffprobe output, in order.
fn vals(probe: &str, key: &str) -> Vec<String> {
    probe
        .lines()
        .filter_map(|l| l.strip_prefix(&format!("{}=", key)).map(|v| v.to_string()))
        .collect()
}

fn f(v: &str) -> f64 {
    v.parse().unwrap_or(f64::NAN)
}

/// Full decode must produce zero errors.
fn decode_clean(p: &Path) {
    let o = Command::new("ffmpeg").args(["-v", "error", "-i", s(p), "-f", "null", "-"]).output().expect("run ffmpeg");
    assert!(o.status.success(), "decode failed");
    assert!(o.stderr.is_empty(), "decode errors: {}", String::from_utf8_lossy(&o.stderr));
}

fn assert_faststart(p: &Path) {
    let b = top_boxes(p);
    let moov = b.iter().position(|x| x == "moov").expect("moov present");
    let mdat = b.iter().position(|x| x == "mdat").expect("mdat present");
    assert!(moov < mdat, "moov must come before mdat: {:?}", b);
    assert!(!b.iter().any(|x| x == "moof"), "output must not be fragmented: {:?}", b);
}

fn check_merged(out: &Path, secs: f64) -> String {
    let p = probe(out);
    println!("--- ffprobe {} ---\n{}", out.display(), p);
    assert_eq!(vals(&p, "codec_type"), vec!["video", "audio"], "two streams, video first");
    for d in vals(&p, "duration") {
        assert!((f(&d) - secs).abs() < 0.04, "duration {} not ≈ {}", d, secs);
    }
    for st in vals(&p, "start_time") {
        assert!(f(&st).abs() < 0.001, "start_time {} must be 0", st);
    }
    assert_faststart(out);
    decode_clean(out);
    p
}

#[test]
fn merge_fragmented_12s() {
    if !have_ffmpeg() {
        return;
    }
    let d = workdir("merge12");
    let (v, a, out) = (d.join("v.mp4"), d.join("a.m4a"), d.join("out.mp4"));
    gen_frag_video(&v, 12, "1280x720", &["-preset", "veryfast"]);
    gen_frag_audio(&a, 12);
    assert!(count_boxes(&v, b"moof") >= 10, "video input should have many fragments");
    assert!(count_boxes(&a, b"moof") >= 10, "audio input should have many fragments");
    assert!(count_boxes(&v, b"sidx") >= 1, "video input should have sidx");

    let mut last = -1.0f32;
    let mut mono = true;
    nexa_media::merge_dash_mp4(&v, &a, &out, &mut |p| {
        if p < last {
            mono = false;
        }
        last = p;
    })
    .expect("merge");
    assert!(mono && (last - 1.0).abs() < 1e-6, "progress must rise monotonically to 1.0");
    let p = check_merged(&out, 12.0);
    assert_eq!(vals(&p, "nb_frames")[0], "360");
    assert_eq!(vals(&p, "codec_name"), vec!["h264", "aac"]);
    assert!(!d.join("out.mp4.part").exists());
    let _ = std::fs::remove_dir_all(&d);
}

#[test]
fn merge_fragmented_65s_bframes() {
    if !have_ffmpeg() {
        return;
    }
    let d = workdir("merge65");
    let (v, a, out) = (d.join("v.mp4"), d.join("a.m4a"), d.join("out.mp4"));
    // High profile with 3 B-frames -> composition offsets (ctts) required.
    gen_frag_video(&v, 65, "640x360", &["-preset", "veryfast", "-profile:v", "high", "-bf", "3"]);
    gen_frag_audio(&a, 65);
    nexa_media::merge_dash_mp4(&v, &a, &out, &mut |_| {}).expect("merge");
    let p = check_merged(&out, 65.0);
    assert_eq!(vals(&p, "nb_frames")[0], "1950");
    assert!(count_boxes(&out, b"ctts") >= 1, "B-frame output must contain ctts");
    assert!(count_boxes(&out, b"stss") >= 1, "video must have a sync sample table");
    // Timestamps of the first packets must start at 0 for both streams and
    // the A/V packet timestamps must be monotonic per stream.
    let o = Command::new("ffprobe")
        .args(["-v", "error", "-show_entries", "packet=stream_index,dts_time", "-of", "csv=p=0", s(&out)])
        .output()
        .expect("ffprobe packets");
    let txt = String::from_utf8_lossy(&o.stdout);
    let mut last = [f64::MIN, f64::MIN];
    for l in txt.lines() {
        let mut it = l.split(',');
        let (Some(si), Some(t)) = (it.next(), it.next()) else { continue };
        let i: usize = si.trim().parse().unwrap_or(0);
        let t = f(t.trim());
        assert!(t >= last[i], "non-monotonic dts in stream {}", i);
        last[i] = t;
    }
    let _ = std::fs::remove_dir_all(&d);
}

/// Per-frame MD5 list (decoded video, or copied audio packets).
fn framemd5(p: &Path, map: &str, copy: bool) -> Vec<String> {
    let mut args = vec!["-v", "error", "-i", s(p), "-map", map];
    if copy {
        args.extend_from_slice(&["-c", "copy"]);
    }
    args.extend_from_slice(&["-f", "framemd5", "-"]);
    let o = Command::new("ffmpeg").args(&args).output().expect("framemd5");
    String::from_utf8_lossy(&o.stdout)
        .lines()
        .filter(|l| !l.starts_with('#'))
        .filter_map(|l| l.rsplit(',').next().map(|x| x.trim().to_string()))
        .collect()
}

#[test]
fn merge_is_bit_exact_and_64bit_layout_works() {
    if !have_ffmpeg() {
        return;
    }
    let d = workdir("exact");
    let (v, a, out) = (d.join("v.mp4"), d.join("a.m4a"), d.join("out.mp4"));
    gen_frag_video(&v, 20, "640x360", &["-preset", "veryfast", "-bf", "3"]);
    gen_frag_audio(&a, 20);
    // Exercise the >4 GiB layout (co64 + 64-bit mdat header) on a small file.
    nexa_media::__force_64bit_layout(true);
    let r = nexa_media::merge_dash_mp4(&v, &a, &out, &mut |_| {});
    nexa_media::__force_64bit_layout(false);
    r.expect("merge");
    assert!(count_boxes(&out, b"co64") >= 2, "co64 expected");
    check_merged(&out, 20.0);
    // Every decoded video frame and every audio packet must be identical.
    let (v1, v2) = (framemd5(&v, "0:v", false), framemd5(&out, "0:v", false));
    assert_eq!(v1.len(), 600);
    assert_eq!(v1, v2, "decoded video frames differ");
    let (a1, a2) = (framemd5(&a, "0:a", true), framemd5(&out, "0:a", true));
    assert!(!a1.is_empty());
    assert_eq!(a1, a2, "audio packets differ");
    let _ = std::fs::remove_dir_all(&d);
}

#[test]
fn merge_plain_non_fragmented_inputs() {
    if !have_ffmpeg() {
        return;
    }
    let d = workdir("plain");
    let (v, a, out) = (d.join("v.mp4"), d.join("a.m4a"), d.join("out.mp4"));
    ffmpeg(&["-f", "lavfi", "-i", "testsrc2=size=640x360:rate=25", "-t", "8", "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-an", s(&v)]);
    ffmpeg(&["-f", "lavfi", "-i", "sine=f=300:sample_rate=48000", "-ac", "2", "-t", "8", "-c:a", "aac", s(&a)]);
    assert_eq!(count_boxes(&v, b"moof"), 0);
    nexa_media::merge_dash_mp4(&v, &a, &out, &mut |_| {}).expect("merge plain");
    check_merged(&out, 8.0);
    let _ = std::fs::remove_dir_all(&d);
}

#[test]
fn remux_audio_fragmented() {
    if !have_ffmpeg() {
        return;
    }
    let d = workdir("remux");
    let (a, out) = (d.join("a.m4a"), d.join("out.m4a"));
    gen_frag_audio(&a, 12);
    nexa_media::remux_audio_m4a(&a, &out).expect("remux");
    let p = probe(&out);
    println!("--- ffprobe {} ---\n{}", out.display(), p);
    assert_eq!(vals(&p, "codec_type"), vec!["audio"]);
    assert!((f(&vals(&p, "duration")[0]) - 12.0).abs() < 0.1);
    assert!(f(&vals(&p, "start_time")[0]).abs() < 0.001);
    assert_faststart(&out);
    assert_eq!(&std::fs::read(&out).unwrap()[8..12], b"M4A ", "major brand M4A");
    decode_clean(&out);
    let _ = std::fs::remove_dir_all(&d);
}

fn mp3_case(name: &str, input_gen: &dyn Fn(&Path), secs: f64, kbps: u32) {
    let d = workdir(name);
    let (a, out) = (d.join("a.m4a"), d.join("out.mp3"));
    input_gen(&a);
    let title = "Test Title — টেস্ট গান";
    nexa_media::m4a_to_mp3(&a, &out, kbps, Some(title), Some("Nexa Artist"), &mut |_| {}).expect("mp3");
    let p = probe(&out);
    println!("--- ffprobe {} ---\n{}", out.display(), p);
    assert_eq!(vals(&p, "codec_name"), vec!["mp3"]);
    assert_eq!(vals(&p, "format_name"), vec!["mp3"]);
    let dur = f(&vals(&p, "duration")[0]);
    assert!((dur - secs).abs() <= 0.2, "mp3 duration {} not ≈ {}", dur, secs);
    assert_eq!(vals(&p, "bit_rate")[0], (kbps * 1000).to_string(), "stream bitrate");
    assert_eq!(vals(&p, "channels")[0], "2");
    assert_eq!(vals(&p, "TAG:title"), vec![title.to_string()]);
    assert_eq!(vals(&p, "TAG:artist"), vec!["Nexa Artist".to_string()]);
    decode_clean(&out);
    let _ = std::fs::remove_dir_all(&d);
}

#[test]
fn mp3_from_fragmented_m4a_192() {
    if !have_ffmpeg() {
        return;
    }
    mp3_case("mp3frag", &|a| gen_frag_audio(a, 12), 12.0, 192);
}

#[test]
fn mp3_from_plain_m4a_320_48k_mono() {
    if !have_ffmpeg() {
        return;
    }
    mp3_case(
        "mp3plain",
        &|a| ffmpeg(&["-f", "lavfi", "-i", "sine=f=1000:sample_rate=48000", "-ac", "1", "-t", "7", "-c:a", "aac", s(a)]),
        7.0,
        320,
    );
}

#[test]
fn bad_input_is_an_error_not_a_panic() {
    let d = workdir("bad");
    let junk = d.join("junk.mp4");
    std::fs::write(&junk, b"this is definitely not an mp4 file at all").unwrap();
    let out = d.join("o.mp4");
    assert!(nexa_media::merge_dash_mp4(&junk, &junk, &out, &mut |_| {}).is_err());
    assert!(nexa_media::m4a_to_mp3(&junk, &d.join("o.mp3"), 192, None, None, &mut |_| {}).is_err());
    assert!(nexa_media::remux_audio_m4a(&junk, &d.join("o.m4a")).is_err());
    assert!(nexa_media::merge_dash_mp4(&d.join("missing.mp4"), &junk, &out, &mut |_| {}).is_err());

    // Truncated real file (cut in the middle of the media data).
    if have_ffmpeg() {
        let a = d.join("a.m4a");
        gen_frag_audio(&a, 5);
        let data = std::fs::read(&a).unwrap();
        let cut = d.join("cut.m4a");
        std::fs::write(&cut, &data[..data.len() * 2 / 3]).unwrap();
        let r = nexa_media::remux_audio_m4a(&cut, &d.join("o2.m4a"));
        assert!(r.is_err(), "truncated input must fail");
        println!("truncated input error: {}", r.unwrap_err());
        // Random byte corruption must never panic (error or success both ok).
        let mut bad = data.clone();
        for i in (0..bad.len()).step_by(97) {
            bad[i] ^= 0x5a;
        }
        let corrupt = d.join("corrupt.m4a");
        std::fs::write(&corrupt, &bad).unwrap();
        let _ = nexa_media::remux_audio_m4a(&corrupt, &d.join("o3.m4a"));
        let _ = nexa_media::m4a_to_mp3(&corrupt, &d.join("o3.mp3"), 128, None, None, &mut |_| {});
    }
    assert!(!out.exists());
    let _ = std::fs::remove_dir_all(&d);
}
