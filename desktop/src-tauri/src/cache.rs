//! 1.0.6 — Settings › Storage: the app's cache size and "Clear cache".
//! Only CACHE folders are counted / cleared: the web view's HTTP cache (thumbnails, avatars, pictures
//! and scripts it saved), its code / GPU shader caches, CacheStorage, and NexaTube's own unfinished
//! download parts. Never touched: downloaded videos/music, the sign-in cookies, the web view's local
//! storage, NexaTube's library / history / settings (the "store" folder).
//!
//! Where the web view keeps its cache (Tauri 2 defaults, identifier com.nexa.tube.desktop):
//!   Windows (WebView2):  %LOCALAPPDATA%\<id>\EBWebView\Default\{Cache, Code Cache, GPUCache, …}
//!                        + EBWebView\{GrShaderCache, ShaderCache, GraphiteDawnCache}
//!   macOS (WKWebView):   ~/Library/Caches/<id>/…  (cookies live in ~/Library/HTTPStorages, not here)
//!   Linux (WebKitGTK):   ~/.local/share/<id>/{WebKitCache, CacheStorage} + ~/.cache/<id>
//! Files the running web view still holds open (Windows locks them) are removed the next time
//! NexaTube starts, before the web view opens them again.
use serde::Serialize;
use std::path::{Path, PathBuf};
use tauri::{AppHandle, Manager};

const PENDING: &str = "clear-cache-on-start";

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CacheInfo {
    /// bytes in all cache folders
    pub bytes: u64,
    /// one line per folder (for diagnostics)
    pub parts: Vec<(String, u64)>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ClearResult {
    pub freed: u64,
    /// bytes that could not be removed now (in use); removed on the next start
    pub left: u64,
    pub pending_next_start: bool,
    /// skipped because a download is running
    pub skipped_downloads: bool,
}

fn webview_cache_dirs(local_data: &Path, cache: &Path) -> Vec<PathBuf> {
    let mut v = Vec::new();
    if cfg!(target_os = "windows") {
        let eb = local_data.join("EBWebView");
        for d in ["Cache", "Code Cache", "GPUCache", "DawnGraphiteCache", "DawnWebGPUCache", "Service Worker/CacheStorage", "Service Worker/ScriptCache"] {
            v.push(eb.join("Default").join(d));
        }
        for d in ["GrShaderCache", "ShaderCache", "GraphiteDawnCache"] {
            v.push(eb.join(d));
        }
        // on Windows the "cache dir" is the same folder as the data dir (cookies!) -> only its downloads part
    } else if cfg!(target_os = "macos") {
        // ~/Library/Caches/<id>: everything in it is cache (WebKit NetworkCache, fsCachedData, …)
        if let Ok(rd) = std::fs::read_dir(cache) {
            for e in rd.flatten() {
                if e.file_name() != "downloads" {
                    v.push(e.path());
                }
            }
        }
    } else {
        for d in ["WebKitCache", "CacheStorage"] {
            v.push(local_data.join(d));
        }
        if let Ok(rd) = std::fs::read_dir(cache) {
            for e in rd.flatten() {
                if e.file_name() != "downloads" {
                    v.push(e.path());
                }
            }
        }
    }
    v
}

fn dirs(app: &AppHandle) -> Result<(Vec<PathBuf>, PathBuf, PathBuf), String> {
    let local = app.path().app_local_data_dir().map_err(|e| e.to_string())?;
    let cache = app.path().app_cache_dir().map_err(|e| e.to_string())?;
    let downloads = cache.join("downloads");
    Ok((webview_cache_dirs(&local, &cache), downloads, local))
}

fn size_of(p: &Path) -> u64 {
    let Ok(m) = std::fs::symlink_metadata(p) else { return 0 };
    if m.is_file() {
        return m.len();
    }
    if !m.is_dir() {
        return 0;
    }
    std::fs::read_dir(p).map(|rd| rd.flatten().map(|e| size_of(&e.path())).sum()).unwrap_or(0)
}

/// Removes everything inside `p` (and `p` itself if it is a file); returns bytes freed.
fn clear(p: &Path) -> u64 {
    let Ok(m) = std::fs::symlink_metadata(p) else { return 0 };
    if m.is_file() || m.file_type().is_symlink() {
        let n = m.len();
        return if std::fs::remove_file(p).is_ok() { n } else { 0 };
    }
    let mut freed = 0;
    if let Ok(rd) = std::fs::read_dir(p) {
        for e in rd.flatten() {
            freed += clear(&e.path());
        }
    }
    let _ = std::fs::remove_dir(p); // only succeeds when empty; the web view recreates its folders
    freed
}

#[tauri::command]
pub fn cache_info(app: AppHandle) -> Result<CacheInfo, String> {
    let (list, downloads, _) = dirs(&app)?;
    let mut parts: Vec<(String, u64)> = list.iter().map(|p| (p.to_string_lossy().into_owned(), size_of(p))).collect();
    parts.push((downloads.to_string_lossy().into_owned(), size_of(&downloads)));
    parts.retain(|(_, n)| *n > 0);
    Ok(CacheInfo { bytes: parts.iter().map(|(_, n)| n).sum(), parts })
}

#[tauri::command]
pub async fn cache_clear(app: AppHandle) -> Result<ClearResult, String> {
    let (list, downloads, local) = dirs(&app)?;
    let busy = crate::downloads::active() > 0;
    tauri::async_runtime::spawn_blocking(move || {
        let mut freed = 0;
        for p in &list {
            freed += clear(p);
        }
        if !busy {
            freed += clear(&downloads);
        }
        let left: u64 = list.iter().map(|p| size_of(p)).sum();
        let pending = left > 0;
        if pending {
            let _ = std::fs::create_dir_all(&local);
            let _ = std::fs::write(local.join(PENDING), b"1");
        }
        ClearResult { freed, left, pending_next_start: pending, skipped_downloads: busy }
    })
    .await
    .map_err(|e| e.to_string())
}

/// Called at the very start (before any web view exists): finishes a "Clear cache" whose files
/// were still in use. Paths are worked out by hand because there is no AppHandle yet.
pub fn finish_pending_clear(identifier: &str) {
    let local: Option<PathBuf> = if cfg!(target_os = "windows") {
        std::env::var_os("LOCALAPPDATA").map(|d| PathBuf::from(d).join(identifier))
    } else if cfg!(target_os = "macos") {
        std::env::var_os("HOME").map(|h| PathBuf::from(h).join("Library/Application Support").join(identifier))
    } else {
        std::env::var_os("XDG_DATA_HOME")
            .map(PathBuf::from)
            .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join(".local/share")))
            .map(|d| d.join(identifier))
    };
    let cache: Option<PathBuf> = if cfg!(target_os = "windows") {
        local.clone()
    } else if cfg!(target_os = "macos") {
        std::env::var_os("HOME").map(|h| PathBuf::from(h).join("Library/Caches").join(identifier))
    } else {
        std::env::var_os("XDG_CACHE_HOME")
            .map(PathBuf::from)
            .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join(".cache")))
            .map(|d| d.join(identifier))
    };
    let (Some(local), Some(cache)) = (local, cache) else { return };
    let marker = local.join(PENDING);
    if !marker.exists() {
        return;
    }
    for p in webview_cache_dirs(&local, &cache) {
        clear(&p);
    }
    let _ = std::fs::remove_file(marker);
}
