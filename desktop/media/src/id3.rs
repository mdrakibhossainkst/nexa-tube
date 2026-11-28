//! Tiny ID3v2.3 tag writer (UTF-16 text frames so any script, e.g. Bengali,
//! is stored correctly; v2.3 is the most widely supported version, including
//! Windows Explorer and older car stereos).

/// Builds an ID3v2.3 tag with optional title / artist (TIT2 / TPE1) and an
/// encoder note (TSSE). Returns an empty vector if nothing is to be written.
pub fn build_id3v23(title: Option<&str>, artist: Option<&str>) -> Vec<u8> {
    let mut frames = Vec::new();
    for (id, val) in [(b"TIT2", title), (b"TPE1", artist)] {
        if let Some(v) = val.map(str::trim).filter(|v| !v.is_empty()) {
            frames.extend_from_slice(&text_frame(id, v));
        }
    }
    if frames.is_empty() {
        return Vec::new();
    }
    frames.extend_from_slice(&text_frame(b"TSSE", "NexaTube (LAME)"));
    // Small padding lets taggers edit in place.
    frames.resize(frames.len() + 256, 0);

    let mut tag = Vec::with_capacity(frames.len() + 10);
    tag.extend_from_slice(b"ID3");
    tag.extend_from_slice(&[3, 0, 0]); // version 2.3.0, no flags
    tag.extend_from_slice(&synchsafe(frames.len() as u32));
    tag.extend_from_slice(&frames);
    tag
}

fn text_frame(id: &[u8; 4], text: &str) -> Vec<u8> {
    // Encoding 1 = UTF-16 with BOM; no terminator needed for single value.
    let mut body = vec![1u8, 0xFF, 0xFE];
    for u in text.encode_utf16() {
        body.extend_from_slice(&u.to_le_bytes());
    }
    let mut f = Vec::with_capacity(body.len() + 10);
    f.extend_from_slice(id);
    f.extend_from_slice(&(body.len() as u32).to_be_bytes()); // v2.3: plain size
    f.extend_from_slice(&[0, 0]);
    f.extend_from_slice(&body);
    f
}

fn synchsafe(n: u32) -> [u8; 4] {
    [((n >> 21) & 0x7f) as u8, ((n >> 14) & 0x7f) as u8, ((n >> 7) & 0x7f) as u8, (n & 0x7f) as u8]
}
