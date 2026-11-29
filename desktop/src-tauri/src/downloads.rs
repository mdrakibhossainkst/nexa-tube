//! Downloads: video (best H.264 MP4 up to the chosen height + AAC audio, merged into one MP4),
//! audio as M4A, or audio converted to MP3. Files go to Videos/NexaTube and Music/NexaTube.
//! Streams are read in 8 MB ranges with retries (stable speed; YouTube throttles long requests).
//! Merging and MP3 encoding are done by our own `nexa_media` crate (no ffmpeg needed).

use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use tauri::{AppHandle, Emitter, Manager};
use tokio::io::AsyncWriteExt;

const CHUNK: u64 = 8 * 1024 * 1024;

#[derive(Deserialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct Part {
    pub url: String,
    pub size: u64,
}

#[derive(Deserialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct DownloadJob {
    pub key: String,
    /// "video" | "m4a" | "mp3"
    pub kind: String,
    pub title: String,
    pub artist: String,
    pub user_agent: String,
    pub video: Option<Part>,
    pub audio: Option<Part>,
    /// Muxed stream used when there is no separate video+audio pair.
    pub muxed: Option<Part>,
}

#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
struct Progress {
    key: String,
    state: String,
    progress: f32,
    path: Option<String>,
    error: Option<String>,
    size: Option<u64>,
}

fn cancels() -> &'static Mutex<HashMap<String, Arc<AtomicBool>>> {
    static C: OnceLock<Mutex<HashMap<String, Arc<AtomicBool>>>> = OnceLock::new();
    C.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Number of downloads running right now (1.0.6: "Clear cache" leaves their parts alone).
pub fn active() -> usize {
    cancels().lock().map(|m| m.len()).unwrap_or(0)
}

pub fn cancel(key: &str) {
    if let Some(c) = cancels().lock().unwrap().get(key) {
        c.store(true, Ordering::SeqCst);
    }
}

/// File-name safe title (Windows forbids <>:"/\|?* and trailing dots/spaces).
pub fn safe_name(s: &str) -> String {
    let mut out: String = s
        .chars()
        .map(|c| if "<>:\"/\\|?*".contains(c) || c.is_control() { ' ' } else { c })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ");
    if out.chars().count() > 120 {
        out = out.chars().take(120).collect();
    }
    let out = out.trim_end_matches(['.', ' ']).to_string();
    if out.is_empty() { "NexaTube".into() } else { out }
}

fn unique(dir: &Path, base: &str, ext: &str) -> PathBuf {
    let mut p = dir.join(format!("{base}.{ext}"));
    let mut i = 2;
    while p.exists() {
        p = dir.join(format!("{base} ({i}).{ext}"));
        i += 1;
    }
    p
}

pub fn videos_dir(app: &AppHandle) -> PathBuf {
    app.path().video_dir().or_else(|_| app.path().download_dir()).unwrap_or_else(|_| std::env::temp_dir()).join("NexaTube")
}
pub fn music_dir(app: &AppHandle) -> PathBuf {
    app.path().audio_dir().or_else(|_| app.path().download_dir()).unwrap_or_else(|_| std::env::temp_dir()).join("NexaTube")
}

pub fn start(app: AppHandle, client: reqwest::Client, job: DownloadJob) {
    let flag = Arc::new(AtomicBool::new(false));
    cancels().lock().unwrap().insert(job.key.clone(), flag.clone());
    tauri::async_runtime::spawn(async move {
        let key = job.key.clone();
        let emit = |state: &str, p: f32, path: Option<String>, err: Option<String>, size: Option<u64>| {
            let _ = app.emit("download-progress", Progress { key: key.clone(), state: state.into(), progress: p, path, error: err, size });
        };
        emit("running", 0.0, None, None, None);
        let res = run(&app, &client, &job, &flag, &emit).await;
        match res {
            Ok(path) => {
                let size = std::fs::metadata(&path).map(|m| m.len()).ok();
                emit("done", 1.0, Some(path.to_string_lossy().into_owned()), None, size)
            }
            Err(e) if flag.load(Ordering::SeqCst) => emit("cancelled", 0.0, None, Some(e), None),
            Err(e) => emit("failed", 0.0, None, Some(e), None),
        }
        cancels().lock().unwrap().remove(&job.key);
    });
}

async fn run(
    app: &AppHandle,
    client: &reqwest::Client,
    job: &DownloadJob,
    flag: &Arc<AtomicBool>,
    emit: &(dyn Fn(&str, f32, Option<String>, Option<String>, Option<u64>) + Sync),
) -> Result<PathBuf, String> {
    let tmp = app.path().app_cache_dir().map_err(|e| e.to_string())?.join("downloads");
    tokio::fs::create_dir_all(&tmp).await.map_err(|e| e.to_string())?;
    let base = safe_name(&job.title);
    match job.kind.as_str() {
        "video" => {
            let dir = videos_dir(app);
            tokio::fs::create_dir_all(&dir).await.map_err(|e| e.to_string())?;
            if let (Some(v), Some(a)) = (&job.video, &job.audio) {
                let total = (v.size + a.size).max(1) as f32;
                let vp = tmp.join(format!("{}.v.mp4", job.key));
                let ap = tmp.join(format!("{}.a.m4a", job.key));
                fetch(client, &v.url, &job.user_agent, &vp, flag, |n| emit("running", 0.95 * n as f32 / total, None, None, None)).await?;
                let vs = v.size as f32;
                fetch(client, &a.url, &job.user_agent, &ap, flag, |n| emit("running", 0.95 * (vs + n as f32) / total, None, None, None)).await?;
                emit("merging", 0.95, None, None, None);
                let out = unique(&dir, &base, "mp4");
                let (vp2, ap2, out2) = (vp.clone(), ap.clone(), out.clone());
                tokio::task::spawn_blocking(move || nexa_media::merge_dash_mp4(&vp2, &ap2, &out2, &mut |_| {}))
                    .await
                    .map_err(|e| e.to_string())??;
                let _ = tokio::fs::remove_file(&vp).await;
                let _ = tokio::fs::remove_file(&ap).await;
                Ok(out)
            } else if let Some(m) = &job.muxed {
                let out = unique(&dir, &base, "mp4");
                let total = m.size.max(1) as f32;
                fetch(client, &m.url, &job.user_agent, &out, flag, |n| emit("running", n as f32 / total, None, None, None)).await?;
                Ok(out)
            } else {
                Err("No downloadable stream".into())
            }
        }
        "m4a" | "mp3" => {
            let a = job.audio.as_ref().ok_or("No audio stream")?;
            let dir = music_dir(app);
            tokio::fs::create_dir_all(&dir).await.map_err(|e| e.to_string())?;
            let total = a.size.max(1) as f32;
            let mp3 = job.kind == "mp3";
            let scale = if mp3 { 0.7 } else { 1.0 };
            let ap = tmp.join(format!("{}.a.m4a", job.key));
            fetch(client, &a.url, &job.user_agent, &ap, flag, |n| emit("running", scale * n as f32 / total, None, None, None)).await?;
            if !mp3 {
                let out = unique(&dir, &base, "m4a");
                // A DASH m4a is fragmented; rewrite it as a normal m4a so every player opens it.
                let (ap2, out2) = (ap.clone(), out.clone());
                let r = tokio::task::spawn_blocking(move || nexa_media::remux_audio_m4a(&ap2, &out2)).await.map_err(|e| e.to_string())?;
                if r.is_err() {
                    tokio::fs::copy(&ap, &out).await.map_err(|e| e.to_string())?;
                }
                let _ = tokio::fs::remove_file(&ap).await;
                return Ok(out);
            }
            emit("merging", 0.7, None, None, None);
            let out = unique(&dir, &base, "mp3");
            let (ap2, out2, t, ar) = (ap.clone(), out.clone(), job.title.clone(), job.artist.clone());
            let app2 = app.clone();
            let key = job.key.clone();
            tokio::task::spawn_blocking(move || {
                nexa_media::m4a_to_mp3(&ap2, &out2, 192, Some(&t), Some(&ar), &mut |p| {
                    let _ = app2.emit("download-progress", Progress { key: key.clone(), state: "merging".into(), progress: 0.7 + 0.3 * p, path: None, error: None, size: None });
                })
            })
            .await
            .map_err(|e| e.to_string())??;
            let _ = tokio::fs::remove_file(&ap).await;
            Ok(out)
        }
        _ => Err("Unknown download type".into()),
    }
}

/// Downloads [url] to [path] in 8 MB ranges; retries each range (network drops) up to 6 times.
pub async fn fetch(
    client: &reqwest::Client,
    url: &str,
    ua: &str,
    path: &Path,
    flag: &Arc<AtomicBool>,
    mut progress: impl FnMut(u64),
) -> Result<u64, String> {
    let mut file = tokio::fs::File::create(path).await.map_err(|e| e.to_string())?;
    let mut pos: u64 = 0;
    let mut total: Option<u64> = None;
    let mut last_emit = std::time::Instant::now();
    loop {
        if flag.load(Ordering::SeqCst) {
            return Err("Cancelled".into());
        }
        if let Some(t) = total {
            if pos >= t {
                break;
            }
        }
        let end = match total { Some(t) => (pos + CHUNK).min(t) - 1, None => pos + CHUNK - 1 };
        let mut attempt = 0;
        let got = loop {
            attempt += 1;
            let r = client.get(url).header("User-Agent", ua).header("Range", format!("bytes={pos}-{end}")).send().await;
            match r {
                Ok(mut resp) if resp.status().is_success() => {
                    if total.is_none() {
                        total = resp
                            .headers()
                            .get("content-range")
                            .and_then(|v| v.to_str().ok())
                            .and_then(|s| s.rsplit('/').next())
                            .and_then(|s| s.parse().ok());
                    }
                    let mut n: u64 = 0;
                    let mut failed = false;
                    loop {
                        match resp.chunk().await {
                            Ok(Some(b)) => {
                                file.write_all(&b).await.map_err(|e| e.to_string())?;
                                n += b.len() as u64;
                                if last_emit.elapsed().as_millis() > 300 {
                                    last_emit = std::time::Instant::now();
                                    progress(pos + n);
                                }
                                if flag.load(Ordering::SeqCst) {
                                    return Err("Cancelled".into());
                                }
                            }
                            Ok(None) => break,
                            Err(_) => { failed = true; break; }
                        }
                    }
                    if !failed || n > 0 {
                        break n;
                    }
                }
                Ok(resp) if resp.status().as_u16() == 416 => break 0,
                Ok(resp) if attempt >= 6 => return Err(format!("HTTP {}", resp.status().as_u16())),
                Err(e) if attempt >= 6 => return Err(e.to_string()),
                _ => {}
            }
            tokio::time::sleep(std::time::Duration::from_secs(2 * attempt as u64)).await;
        };
        pos += got;
        progress(pos);
        if got == 0 || (total.is_none() && got < CHUNK) {
            break;
        }
    }
    file.flush().await.map_err(|e| e.to_string())?;
    if pos == 0 {
        return Err("Empty download".into());
    }
    Ok(pos)
}
