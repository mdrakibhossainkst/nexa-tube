//! NexaTube desktop (Windows, macOS, Linux) — Rust side.
//! The UI is the same Liquid Glass design as the Android app, written in React (src/).
//! Rust does: network requests (own User-Agent, no CORS limits), the local media relay,
//! downloads + MP4 merge + MP3 encode, JSON storage, YouTube sign-in for "Import from YouTube"
//! and app updates (1.0.5: signed in-app updates with automatic restart).

mod awake;
mod cache;
mod downloads;
mod proxy;

use serde::Serialize;
use std::collections::HashMap;
use std::sync::atomic::AtomicBool;
use std::sync::Arc;
use tauri::{AppHandle, Emitter, Manager, State, WebviewUrl, WebviewWindowBuilder};

struct Net(reqwest::Client);

fn build_client() -> reqwest::Client {
    reqwest::Client::builder()
        .connect_timeout(std::time::Duration::from_secs(20))
        .read_timeout(std::time::Duration::from_secs(40))
        .gzip(true)
        .build()
        .expect("http client")
}

#[derive(Serialize)]
struct HttpResponse {
    status: u16,
    body: String,
    headers: HashMap<String, String>,
}

/// Generic HTTP request for the UI (YouTube InnerTube, GitHub releases, stats ping).
#[tauri::command]
async fn http_request(net: State<'_, Net>, method: String, url: String, headers: HashMap<String, String>, body: Option<String>) -> Result<HttpResponse, String> {
    let m = reqwest::Method::from_bytes(method.as_bytes()).map_err(|e| e.to_string())?;
    let mut req = net.0.request(m, &url).timeout(std::time::Duration::from_secs(45));
    for (k, v) in headers {
        req = req.header(k, v);
    }
    if let Some(b) = body {
        req = req.body(b);
    }
    let r = req.send().await.map_err(|e| e.to_string())?;
    let status = r.status().as_u16();
    let headers = r.headers().iter().filter_map(|(k, v)| v.to_str().ok().map(|v| (k.as_str().to_string(), v.to_string()))).collect();
    let body = r.text().await.map_err(|e| e.to_string())?;
    Ok(HttpResponse { status, body, headers })
}

#[tauri::command]
async fn proxy_base() -> Result<String, String> {
    for _ in 0..50 {
        if let Some(b) = proxy::base() {
            return Ok(b);
        }
        tokio::time::sleep(std::time::Duration::from_millis(100)).await;
    }
    Err("media relay not running".into())
}

fn store_path(app: &AppHandle, key: &str) -> Result<std::path::PathBuf, String> {
    if key.is_empty() || !key.chars().all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-') {
        return Err("bad key".into());
    }
    let dir = app.path().app_data_dir().map_err(|e| e.to_string())?.join("store");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    Ok(dir.join(format!("{key}.json")))
}

#[tauri::command]
fn store_get(app: AppHandle, key: String) -> Result<Option<String>, String> {
    let p = store_path(&app, &key)?;
    Ok(std::fs::read_to_string(p).ok())
}

/// Atomic write (temp file + rename) so a crash never leaves a half-written library.
#[tauri::command]
fn store_set(app: AppHandle, key: String, value: String) -> Result<(), String> {
    let p = store_path(&app, &key)?;
    let tmp = p.with_extension("json.tmp");
    std::fs::write(&tmp, value).map_err(|e| e.to_string())?;
    std::fs::rename(&tmp, &p).map_err(|e| e.to_string())
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct AppInfo {
    version: String,
    os: String,
    arch: String,
    os_version: String,
    videos_dir: String,
    music_dir: String,
    install_kind: String,
}

fn install_kind() -> String {
    if cfg!(target_os = "linux") {
        if std::env::var_os("APPIMAGE").is_some() {
            return "appimage".into();
        }
        if std::path::Path::new("/usr/bin/rpm").exists() && !std::path::Path::new("/usr/bin/dpkg").exists() {
            return "rpm".into();
        }
        return "deb".into();
    }
    if cfg!(target_os = "windows") { "exe".into() } else { "dmg".into() }
}

fn os_version() -> String {
    #[cfg(target_os = "macos")]
    {
        if let Ok(o) = std::process::Command::new("sw_vers").arg("-productVersion").output() {
            return String::from_utf8_lossy(&o.stdout).trim().to_string();
        }
    }
    #[cfg(target_os = "linux")]
    {
        if let Ok(s) = std::fs::read_to_string("/etc/os-release") {
            let get = |k: &str| s.lines().find_map(|l| l.strip_prefix(k).map(|v| v.trim_matches('"').to_string()));
            if let Some(v) = get("PRETTY_NAME=") {
                return v;
            }
        }
    }
    String::new()
}

#[tauri::command]
fn app_info(app: AppHandle) -> AppInfo {
    AppInfo {
        version: app.package_info().version.to_string(),
        os: match std::env::consts::OS { "macos" => "macos", "windows" => "windows", _ => "linux" }.into(),
        arch: std::env::consts::ARCH.into(),
        os_version: os_version(),
        videos_dir: downloads::videos_dir(&app).to_string_lossy().into_owned(),
        music_dir: downloads::music_dir(&app).to_string_lossy().into_owned(),
        install_kind: install_kind(),
    }
}

#[tauri::command]
fn download_start(app: AppHandle, net: State<'_, Net>, job: downloads::DownloadJob) {
    downloads::start(app, net.0.clone(), job);
}

#[tauri::command]
fn download_cancel(key: String) {
    downloads::cancel(&key);
}

#[tauri::command]
fn delete_file(path: String) -> Result<(), String> {
    let p = std::path::Path::new(&path);
    // only files the app itself saved (inside a NexaTube folder)
    if !p.components().any(|c| c.as_os_str() == "NexaTube") {
        return Err("not a NexaTube file".into());
    }
    std::fs::remove_file(p).map_err(|e| e.to_string())
}

#[tauri::command]
fn ensure_dir(path: String) -> Result<(), String> {
    std::fs::create_dir_all(path).map_err(|e| e.to_string())
}

/// Downloads an update installer into the Downloads folder; the UI then opens it.
#[tauri::command]
async fn update_download(app: AppHandle, net: State<'_, Net>, url: String, file_name: String) -> Result<String, String> {
    if !url.starts_with("https://github.com/mdrakibhossainkst/nexa-tube/releases/") {
        return Err("unexpected update URL".into());
    }
    let dir = app.path().download_dir().unwrap_or_else(|_| std::env::temp_dir());
    let path = dir.join(downloads::safe_name(&file_name));
    let flag = Arc::new(AtomicBool::new(false));
    let app2 = app.clone();
    let mut total: u64 = 0;
    if let Ok(r) = net.0.head(&url).send().await {
        total = r.content_length().unwrap_or(0);
    }
    downloads::fetch(&net.0, &url, "NexaTube-Desktop", &path, &flag, move |n| {
        let p = if total > 0 { n as f32 / total as f32 } else { 0.0 };
        let _ = app2.emit("update-progress", p);
    })
    .await?;
    Ok(path.to_string_lossy().into_owned())
}

/// Where the signed latest.json is read from (same list as tauri.conf.json › plugins.updater.endpoints).
/// The website keeps a cached copy (no GitHub rate limit); GitHub's own file is the fallback.
const UPDATE_SOURCES: [&str; 2] = [
    "https://nexatube.pages.dev/api/latest.json",
    "https://github.com/mdrakibhossainkst/nexa-tube/releases/latest/download/latest.json",
];

/// 1.0.5 — in-app update exactly like Nexa TG Drive: checks latest.json on the newest GitHub
/// release (signed with NexaTube's own updater key), downloads + installs the update while the UI
/// shows a 0→100 % progress bar ("updater-progress" events), then restarts on the new version.
#[tauri::command]
async fn updater_install(app: AppHandle) -> Result<(), String> {
    use std::sync::atomic::{AtomicU64, Ordering};
    use tauri_plugin_updater::UpdaterExt;
    static INSTALLING: AtomicBool = AtomicBool::new(false);
    if INSTALLING.swap(true, Ordering::SeqCst) {
        return Err("An update is already being installed.".into());
    }
    struct Reset;
    impl Drop for Reset {
        fn drop(&mut self) {
            INSTALLING.store(false, std::sync::atomic::Ordering::SeqCst);
        }
    }
    let _reset = Reset;
    // 1.0.6: each update source is tried on its own (the website's cached copy first, then GitHub),
    // so a source that answers with something else (an HTML page, a rate limit) never stops the update.
    let mut update = None;
    let mut errors: Vec<String> = Vec::new();
    for src in UPDATE_SOURCES {
        let url: url::Url = match src.parse() { Ok(u) => u, Err(e) => { errors.push(format!("{src}: {e}")); continue; } };
        let checked = match app.updater_builder().endpoints(vec![url]) {
            Ok(b) => match b.build() { Ok(u) => u.check().await.map_err(|e| e.to_string()), Err(e) => Err(e.to_string()) },
            Err(e) => Err(e.to_string()),
        };
        match checked {
            Ok(Some(u)) => { update = Some(u); break; }
            Ok(None) => { errors.push(format!("{src}: no newer version")); }
            Err(e) => { errors.push(format!("{src}: {e}")); }
        }
    }
    let update = update.ok_or_else(|| {
        if errors.iter().all(|e| e.ends_with("no newer version")) { "No update is available.".to_string() }
        else { format!("could not check for updates: {}", errors.join(" | ")) }
    })?;
    let version = update.version.clone();
    let done = Arc::new(AtomicU64::new(0));
    let (app_p, app_f, dl) = (app.clone(), app.clone(), done.clone());
    let (ver_p, ver_f) = (version.clone(), version.clone());
    let _ = app.emit(
        "updater-progress",
        serde_json::json!({ "phase": "downloading", "version": version, "downloaded": 0, "total": null }),
    );
    update
        .download_and_install(
            move |chunk, total| {
                let now = dl.fetch_add(chunk as u64, Ordering::Relaxed) + chunk as u64;
                let _ = app_p.emit(
                    "updater-progress",
                    serde_json::json!({ "phase": "downloading", "version": ver_p, "downloaded": now, "total": total }),
                );
            },
            move || {
                // on Windows the installer takes over from here and starts the new version itself
                let _ = app_f.emit("updater-progress", serde_json::json!({ "phase": "installing", "version": ver_f }));
            },
        )
        .await
        .map_err(|e| format!("update failed: {e}"))?;
    let _ = app.emit("updater-progress", serde_json::json!({ "phase": "restarting", "version": version }));
    // let the UI show 100 % for a moment, then close and open again on the new version
    tokio::time::sleep(std::time::Duration::from_millis(1200)).await;
    app.restart()
}

#[tauri::command]
fn quit(app: AppHandle) {
    app.exit(0);
}

const LOGIN_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0";

/// Opens Google sign-in for YouTube in its own window (Import from YouTube).
#[tauri::command]
async fn yt_login_open(app: AppHandle) -> Result<(), String> {
    if let Some(w) = app.get_webview_window("ytlogin") {
        let _ = w.set_focus();
        return Ok(());
    }
    let url = "https://accounts.google.com/ServiceLogin?service=youtube&hl=en&continue=https%3A%2F%2Fwww.youtube.com%2Ffeed%2Fchannels";
    WebviewWindowBuilder::new(&app, "ytlogin", WebviewUrl::External(url.parse().map_err(|e: url::ParseError| e.to_string())?))
        .title("Sign in to YouTube — NexaTube")
        .inner_size(520.0, 720.0)
        .user_agent(LOGIN_UA)
        .build()
        .map_err(|e| e.to_string())?;
    Ok(())
}

/// Cookie header for youtube.com once the user has signed in (null while not signed in yet).
/// "closed" when the sign-in window was closed without signing in.
#[tauri::command]
async fn yt_login_cookies(app: AppHandle) -> Result<Option<String>, String> {
    let Some(w) = app.get_webview_window("ytlogin") else { return Ok(Some("closed".into())) };
    let url: url::Url = "https://www.youtube.com/".parse().map_err(|e: url::ParseError| e.to_string())?;
    let cookies = w.cookies_for_url(url).map_err(|e| e.to_string())?;
    let signed_in = cookies.iter().any(|c| c.name() == "SAPISID" || c.name() == "__Secure-3PAPISID");
    let at_youtube = w.url().map(|u| u.host_str().map(|h| h.ends_with("youtube.com")).unwrap_or(false)).unwrap_or(false);
    if !signed_in || !at_youtube {
        return Ok(None);
    }
    let header = cookies.iter().map(|c| format!("{}={}", c.name(), c.value())).collect::<Vec<_>>().join("; ");
    let _ = w.close();
    Ok(Some(header))
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    // 1.0.6: finish a "Clear cache" whose files were in use, before the web view opens them again
    cache::finish_pending_clear("com.nexa.tube.desktop");
    let client = build_client();
    let relay_client = build_client();
    let mut builder = tauri::Builder::default();
    #[cfg(desktop)]
    {
        builder = builder
            .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
                if let Some(w) = app.get_webview_window("main") {
                    let _ = w.unminimize();
                    let _ = w.show();
                    let _ = w.set_focus();
                }
            }))
            .plugin(tauri_plugin_window_state::Builder::default().build())
            .plugin(tauri_plugin_updater::Builder::new().build());
    }
    builder
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_notification::init())
        .manage(Net(client))
        .setup(move |_app| {
            tauri::async_runtime::spawn(async move {
                if let Err(e) = proxy::start(relay_client).await {
                    eprintln!("media relay failed: {e}");
                }
            });
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            awake::keep_awake,
            http_request,
            proxy_base,
            store_get,
            store_set,
            app_info,
            download_start,
            download_cancel,
            delete_file,
            ensure_dir,
            update_download,
            updater_install,
            quit,
            yt_login_open,
            yt_login_cookies,
            cache::cache_info,
            cache::cache_clear
        ])
        .run(tauri::generate_context!())
        .expect("error while running NexaTube");
}
