//! Minimal ISO-BMFF (MP4) box helpers: a bounds-checked byte reader, a child
//! box iterator over in-memory payloads, and box builders for writing.
//!
//! Every read is checked, so malformed input produces an `Err(String)` instead
//! of a panic.

/// Bounds-checked big-endian reader over a byte slice.
pub struct Reader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    pub fn new(data: &'a [u8]) -> Self {
        Reader { data, pos: 0 }
    }

    pub fn remaining(&self) -> usize {
        self.data.len().saturating_sub(self.pos)
    }

    pub fn pos(&self) -> usize {
        self.pos
    }

    pub fn bytes(&mut self, n: usize) -> Result<&'a [u8], String> {
        if self.remaining() < n {
            return Err("unexpected end of box data (file is corrupt or truncated)".into());
        }
        let s = &self.data[self.pos..self.pos + n];
        self.pos += n;
        Ok(s)
    }

    pub fn skip(&mut self, n: usize) -> Result<(), String> {
        self.bytes(n).map(|_| ())
    }

    pub fn u8(&mut self) -> Result<u8, String> {
        Ok(self.bytes(1)?[0])
    }

    pub fn u16(&mut self) -> Result<u16, String> {
        let b = self.bytes(2)?;
        Ok(u16::from_be_bytes([b[0], b[1]]))
    }

    pub fn u24(&mut self) -> Result<u32, String> {
        let b = self.bytes(3)?;
        Ok(u32::from_be_bytes([0, b[0], b[1], b[2]]))
    }

    pub fn u32(&mut self) -> Result<u32, String> {
        let b = self.bytes(4)?;
        Ok(u32::from_be_bytes([b[0], b[1], b[2], b[3]]))
    }

    pub fn i32(&mut self) -> Result<i32, String> {
        Ok(self.u32()? as i32)
    }

    pub fn u64(&mut self) -> Result<u64, String> {
        let b = self.bytes(8)?;
        let mut a = [0u8; 8];
        a.copy_from_slice(b);
        Ok(u64::from_be_bytes(a))
    }

    pub fn i64(&mut self) -> Result<i64, String> {
        Ok(self.u64()? as i64)
    }

    /// Reads the (version, flags) header of a FullBox.
    pub fn full_header(&mut self) -> Result<(u8, u32), String> {
        let v = self.u8()?;
        let f = self.u24()?;
        Ok((v, f))
    }
}

/// A child box found inside an in-memory payload.
pub struct BoxRef<'a> {
    pub typ: [u8; 4],
    /// Entire box including its header.
    pub full: &'a [u8],
    /// Box payload (after the header).
    pub payload: &'a [u8],
}

/// Iterates the boxes contained in `data`. Stops with an error item on a
/// malformed header.
pub fn children(data: &[u8]) -> Children<'_> {
    Children { data, pos: 0, failed: false }
}

pub struct Children<'a> {
    data: &'a [u8],
    pos: usize,
    failed: bool,
}

impl<'a> Iterator for Children<'a> {
    type Item = Result<BoxRef<'a>, String>;

    fn next(&mut self) -> Option<Self::Item> {
        if self.failed || self.pos + 8 > self.data.len() {
            return None;
        }
        let d = &self.data[self.pos..];
        let size32 = u32::from_be_bytes([d[0], d[1], d[2], d[3]]) as u64;
        let typ = [d[4], d[5], d[6], d[7]];
        let (size, header) = match size32 {
            0 => (d.len() as u64, 8usize),
            1 => {
                if d.len() < 16 {
                    self.failed = true;
                    return Some(Err("truncated 64-bit box header".into()));
                }
                let mut a = [0u8; 8];
                a.copy_from_slice(&d[8..16]);
                (u64::from_be_bytes(a), 16usize)
            }
            s => (s, 8usize),
        };
        if size < header as u64 || size > d.len() as u64 {
            self.failed = true;
            return Some(Err(format!(
                "malformed '{}' box (size {} but only {} bytes available)",
                fourcc(&typ),
                size,
                d.len()
            )));
        }
        let size = size as usize;
        self.pos += size;
        Some(Ok(BoxRef { typ, full: &d[..size], payload: &d[header..size] }))
    }
}

/// Finds the first child box of the given type.
pub fn find<'a>(data: &'a [u8], typ: &[u8; 4]) -> Result<Option<BoxRef<'a>>, String> {
    for b in children(data) {
        let b = b?;
        if &b.typ == typ {
            return Ok(Some(b));
        }
    }
    Ok(None)
}

pub fn fourcc(t: &[u8; 4]) -> String {
    t.iter().map(|&c| if c.is_ascii_graphic() { c as char } else { '?' }).collect()
}

// ---------------------------------------------------------------------------
// Writing helpers
// ---------------------------------------------------------------------------

/// Byte buffer with big-endian push helpers.
#[derive(Default)]
pub struct W(pub Vec<u8>);

#[allow(dead_code)]
impl W {
    pub fn new() -> Self {
        W(Vec::new())
    }
    pub fn u8(&mut self, v: u8) -> &mut Self {
        self.0.push(v);
        self
    }
    pub fn u16(&mut self, v: u16) -> &mut Self {
        self.0.extend_from_slice(&v.to_be_bytes());
        self
    }
    pub fn u32(&mut self, v: u32) -> &mut Self {
        self.0.extend_from_slice(&v.to_be_bytes());
        self
    }
    pub fn i32(&mut self, v: i32) -> &mut Self {
        self.0.extend_from_slice(&v.to_be_bytes());
        self
    }
    pub fn u64(&mut self, v: u64) -> &mut Self {
        self.0.extend_from_slice(&v.to_be_bytes());
        self
    }
    pub fn i64(&mut self, v: i64) -> &mut Self {
        self.0.extend_from_slice(&v.to_be_bytes());
        self
    }
    pub fn bytes(&mut self, b: &[u8]) -> &mut Self {
        self.0.extend_from_slice(b);
        self
    }
    pub fn zeros(&mut self, n: usize) -> &mut Self {
        self.0.resize(self.0.len() + n, 0);
        self
    }
}

/// Wraps `payload` into a box of type `typ` (32-bit size; payloads > 4 GiB
/// never occur for metadata boxes).
pub fn make_box(typ: &[u8; 4], payload: &[u8]) -> Vec<u8> {
    let mut v = Vec::with_capacity(payload.len() + 8);
    v.extend_from_slice(&((payload.len() as u32).wrapping_add(8)).to_be_bytes());
    v.extend_from_slice(typ);
    v.extend_from_slice(payload);
    v
}

/// Wraps `payload` into a FullBox with the given version and flags.
pub fn make_full_box(typ: &[u8; 4], version: u8, flags: u32, payload: &[u8]) -> Vec<u8> {
    let mut p = Vec::with_capacity(payload.len() + 4);
    p.push(version);
    p.extend_from_slice(&flags.to_be_bytes()[1..]);
    p.extend_from_slice(payload);
    make_box(typ, &p)
}

/// Container box made of already-built children.
pub fn make_container(typ: &[u8; 4], kids: &[Vec<u8>]) -> Vec<u8> {
    let mut p = Vec::new();
    for k in kids {
        p.extend_from_slice(k);
    }
    make_box(typ, &p)
}
