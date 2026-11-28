//! Small manual-testing CLI:
//!   cargo run --release --example cli -- merge <video> <audio> <out.mp4>
//!   cargo run --release --example cli -- remux <in.m4a> <out.m4a>
//!   cargo run --release --example cli -- mp3 <in.m4a> <out.mp3> [kbps] [title] [artist]
use std::path::Path;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let p = |i: usize| Path::new(a.get(i).map(String::as_str).unwrap_or(""));
    let mut prog = |x: f32| eprint!("\r{:5.1}%", x * 100.0);
    let r = match a.get(1).map(String::as_str) {
        Some("merge") => nexa_media::merge_dash_mp4(p(2), p(3), p(4), &mut prog),
        Some("remux") => nexa_media::remux_audio_m4a(p(2), p(3)),
        Some("mp3") => {
            let kbps = a.get(4).and_then(|k| k.parse().ok()).unwrap_or(192);
            nexa_media::m4a_to_mp3(p(2), p(3), kbps, a.get(5).map(String::as_str), a.get(6).map(String::as_str), &mut prog)
        }
        _ => Err("usage: cli merge|remux|mp3 ...".into()),
    };
    eprintln!();
    if let Err(e) = r {
        eprintln!("error: {}", e);
        std::process::exit(1);
    }
}
