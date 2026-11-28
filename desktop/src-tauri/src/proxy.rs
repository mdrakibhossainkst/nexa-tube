//! Local media relay on 127.0.0.1 (random port).
//!
//! The web view's <video> / dash.js / hls.js load YouTube streams through here because
//!  - YouTube stream URLs must be fetched with the same User-Agent as the client that
//!    resolved them, which a web view cannot set;
//!  - the web view needs CORS headers for MSE (dash.js reads segments with fetch/XHR);
//!  - one long open-ended request gets throttled, so open ranges are served in 8 MB pieces
//!    (the media element simply asks for the next piece).
//! HLS playlists (live streams) are rewritten so every segment also goes through the relay.

use bytes::Bytes;
use futures_util::TryStreamExt;
use http_body_util::{combinators::BoxBody, BodyExt, Full, StreamBody};
use hyper::body::{Frame, Incoming};
use hyper::server::conn::http1;
use hyper::service::service_fn;
use hyper::{Method, Request, Response, StatusCode};
use hyper_util::rt::TokioIo;
use std::convert::Infallible;
use std::sync::OnceLock;
use tokio::net::TcpListener;

const PIECE: u64 = 8 * 1024 * 1024;
static BASE: OnceLock<String> = OnceLock::new();

type Body = BoxBody<Bytes, std::io::Error>;

fn full(b: impl Into<Bytes>) -> Body {
    Full::new(b.into()).map_err(|never: Infallible| match never {}).boxed()
}

pub fn base() -> Option<String> {
    BASE.get().cloned()
}

pub async fn start(client: reqwest::Client) -> std::io::Result<String> {
    let listener = TcpListener::bind("127.0.0.1:0").await?;
    let port = listener.local_addr()?.port();
    let base = format!("http://127.0.0.1:{port}");
    let _ = BASE.set(base.clone());
    tokio::spawn(async move {
        loop {
            let Ok((stream, _)) = listener.accept().await else { continue };
            let client = client.clone();
            tokio::spawn(async move {
                let svc = service_fn(move |req| handle(req, client.clone()));
                let _ = http1::Builder::new().serve_connection(TokioIo::new(stream), svc).await;
            });
        }
    });
    Ok(base)
}

fn cors(mut r: Response<Body>) -> Response<Body> {
    let h = r.headers_mut();
    h.insert("Access-Control-Allow-Origin", "*".parse().unwrap());
    h.insert("Access-Control-Allow-Headers", "Range, Content-Type".parse().unwrap());
    h.insert("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS".parse().unwrap());
    h.insert("Access-Control-Expose-Headers", "Content-Range, Content-Length, Accept-Ranges".parse().unwrap());
    r
}

fn error(code: StatusCode, msg: &str) -> Response<Body> {
    let mut r = Response::new(full(msg.to_string()));
    *r.status_mut() = code;
    cors(r)
}

/// Parses "bytes=a-b" / "bytes=a-". Suffix ranges ("bytes=-n") are passed on unchanged.
fn parse_range(v: &str) -> Option<(u64, Option<u64>)> {
    let s = v.trim().strip_prefix("bytes=")?;
    let (a, b) = s.split_once('-')?;
    let a: u64 = a.trim().parse().ok()?;
    let b = b.trim();
    Some((a, if b.is_empty() { None } else { b.parse().ok() }))
}

async fn handle(req: Request<Incoming>, client: reqwest::Client) -> Result<Response<Body>, Infallible> {
    if req.method() == Method::OPTIONS {
        return Ok(cors(Response::new(full(""))));
    }
    let q: std::collections::HashMap<String, String> = req
        .uri()
        .query()
        .map(|q| url::form_urlencoded::parse(q.as_bytes()).into_owned().collect())
        .unwrap_or_default();
    let Some(target) = q.get("u").cloned() else { return Ok(error(StatusCode::BAD_REQUEST, "missing u")) };
    let ua = q.get("ua").cloned().unwrap_or_default();
    // Only YouTube / Google media hosts are relayed.
    let host_ok = url::Url::parse(&target)
        .ok()
        .and_then(|u| u.host_str().map(|h| h.to_string()))
        .map(|h| h.ends_with("googlevideo.com") || h.ends_with("youtube.com") || h.ends_with("ytimg.com") || h.ends_with("google.com"))
        .unwrap_or(false);
    if !host_ok {
        return Ok(error(StatusCode::FORBIDDEN, "host not allowed"));
    }

    let mut up = client.get(&target);
    if !ua.is_empty() {
        up = up.header("User-Agent", ua.clone());
    }
    let is_playlist = target.contains(".m3u8") || target.contains("/manifest/hls");
    let range = req.headers().get("range").and_then(|v| v.to_str().ok()).map(|s| s.to_string());
    if !is_playlist {
        match range.as_deref().and_then(parse_range) {
            Some((a, end)) => {
                let cap = a + PIECE - 1;
                let b = end.map(|e| e.min(cap)).unwrap_or(cap);
                up = up.header("Range", format!("bytes={a}-{b}"));
            }
            None => {
                if let Some(r) = &range {
                    up = up.header("Range", r.clone());
                } else {
                    up = up.header("Range", format!("bytes=0-{}", PIECE - 1));
                }
            }
        }
    }
    let resp = match up.send().await {
        Ok(r) => r,
        Err(e) => return Ok(error(StatusCode::BAD_GATEWAY, &e.to_string())),
    };
    let status = resp.status().as_u16();
    let ctype = resp.headers().get("content-type").and_then(|v| v.to_str().ok()).unwrap_or("").to_string();

    if is_playlist || ctype.contains("mpegurl") {
        let text = resp.text().await.unwrap_or_default();
        let base = BASE.get().cloned().unwrap_or_default();
        let enc = |s: &str| url::form_urlencoded::byte_serialize(s.as_bytes()).collect::<String>();
        let out: String = text
            .lines()
            .map(|l| {
                if l.starts_with("http") {
                    format!("{base}/s?u={}&ua={}", enc(l), enc(&ua))
                } else {
                    l.to_string()
                }
            })
            .collect::<Vec<_>>()
            .join("\n");
        let mut r = Response::new(full(out));
        r.headers_mut().insert("Content-Type", "application/vnd.apple.mpegurl".parse().unwrap());
        return Ok(cors(r));
    }

    let mut builder = Response::builder().status(StatusCode::from_u16(status).unwrap_or(StatusCode::BAD_GATEWAY));
    for k in ["content-type", "content-length", "content-range", "accept-ranges"] {
        if let Some(v) = resp.headers().get(k) {
            builder = builder.header(k, v.clone());
        }
    }
    if req.method() == Method::HEAD {
        return Ok(cors(builder.body(full("")).unwrap()));
    }
    let stream = resp.bytes_stream().map_ok(Frame::data).map_err(std::io::Error::other);
    let body: Body = BodyExt::boxed(StreamBody::new(stream));
    Ok(cors(builder.body(body).unwrap_or_else(|_| Response::new(full("")))))
}
