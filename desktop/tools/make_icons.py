"""Desktop icons for NexaTube (1.0.6: standard icns slots + BMP/PNG ico) from the owner's transparent logo, laid out EXACTLY like
Nexa TG Drive's icons: for every icon size the logo gets the same width (share of the canvas)
and the same centre as Nexa TG Drive's logo has at that size. Background stays transparent.
Usage: python3 make_icons.py  (writes src-tauri/icons/)"""
import io, os, struct
from PIL import Image

HOME = os.path.expanduser("~")
TG = f"{HOME}/workspace/nexa-tg-drive/app/src-tauri/icons"
MARK = f"{HOME}/workspace/goals/nexatube-app-build/files/logo/nexatube-mark-clean.png"
OUT = os.path.join(os.path.dirname(__file__), "..", "src-tauri", "icons")
os.makedirs(OUT, exist_ok=True)

mark = Image.open(MARK).convert("RGBA")
mark = mark.crop(mark.split()[3].getbbox())
src_tg = Image.open(f"{HOME}/workspace/nexa-tg-drive/app/src-tauri/icon-source.png").convert("RGBA")

def tg_box(size):
    """Logo box of Nexa TG Drive at this pixel size (from its own icon at that size)."""
    im = src_tg.resize((size, size), Image.LANCZOS)
    for name in os.listdir(TG):
        if name.endswith(".png"):
            t = Image.open(os.path.join(TG, name))
            if t.size == (size, size) and name not in ("tray-color@2x.png", "tray-template@2x.png"):
                im = t.convert("RGBA"); break
    return im.split()[3].getbbox()

def render(size):
    x0, y0, x1, y1 = tg_box(size)
    w = x1 - x0
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    h = w * mark.height / mark.width
    if h > size:  # never taller than the canvas
        h = size; w = h * mark.width / mark.height
    big = mark.resize((max(1, round(w * 4)), max(1, round(h * 4))), Image.LANCZOS)
    m = big.resize((max(1, round(w)), max(1, round(h))), Image.LANCZOS)
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    canvas.alpha_composite(m, (round(cx - m.width / 2), round(cy - m.height / 2)))
    return canvas

def png_bytes(im):
    b = io.BytesIO(); im.save(b, "PNG", optimize=True); return b.getvalue()

pngs = {"32x32.png": 32, "64x64.png": 64, "128x128.png": 128, "128x128@2x.png": 256, "icon.png": 512,
        "Square30x30Logo.png": 30, "Square44x44Logo.png": 44, "Square71x71Logo.png": 71, "Square89x89Logo.png": 89,
        "Square107x107Logo.png": 107, "Square142x142Logo.png": 142, "Square150x150Logo.png": 150,
        "Square284x284Logo.png": 284, "Square310x310Logo.png": 310, "StoreLogo.png": 50}
for name, s in pngs.items():
    render(s).save(os.path.join(OUT, name))
render(1024).save(os.path.join(OUT, "icon-1024.png"))

# 1.0.6: ICO with 16, 20, 24, 32, 40, 48, 64 as classic 32-bit BMP entries (+ AND mask) and 256 as PNG
# (what Windows itself writes; small BMP entries are drawn correctly by every Windows version).
def bmp_entry(im):
    w, h = im.size
    px = im.load()
    xor = bytearray()
    for y in range(h - 1, -1, -1):  # bottom-up
        for x in range(w):
            r, g, b, a = px[x, y]
            xor += bytes((b, g, r, a))
    row = ((w + 31) // 32) * 4
    andm = bytearray()
    for y in range(h - 1, -1, -1):
        bits = bytearray(row)
        for x in range(w):
            if px[x, y][3] == 0:
                bits[x // 8] |= 0x80 >> (x % 8)
        andm += bits
    hdr = struct.pack("<IiiHHIIiiII", 40, w, h * 2, 1, 32, 0, len(xor) + len(andm), 0, 0, 0, 0)
    return hdr + bytes(xor) + bytes(andm)

ICO_SIZES = [16, 20, 24, 32, 40, 48, 64, 256]
data = [png_bytes(render(s)) if s >= 256 else bmp_entry(render(s)) for s in ICO_SIZES]
off = 6 + 16 * len(ICO_SIZES)
ico = struct.pack("<HHH", 0, 1, len(ICO_SIZES))
for s, d in zip(ICO_SIZES, data):
    ico += struct.pack("<BBBBHHII", s % 256, s % 256, 0, 0, 1, 32, len(d), off); off += len(d)
ico += b"".join(data)
open(os.path.join(OUT, "icon.ico"), "wb").write(ico)

# 1.0.6: ICNS with Apple's standard slots. 1.0.5 stored 16/32 px as PNG in icp4/icp5, which macOS
# draws as coloured garbage in small places (title bar, Finder list, DMG volume icon). Now:
#   is32 + s8mk (16 px RGB, RLE + 8-bit mask), il32 + l8mk (32 px), ic11 (16@2x), ic12 (32@2x),
#   ic07 128, ic13 128@2x, ic08 256, ic14 256@2x, ic09 512, ic10 512@2x (1024) as PNG.
def icns_rle(channel: bytes) -> bytes:
    """Apple's PackBits variant used by is32/il32/ih32: 0..127 = n+1 literal bytes, 128..255 = n-125 repeats."""
    out = bytearray(); i = 0; n = len(channel)
    while i < n:
        run = 1
        while i + run < n and run < 130 and channel[i + run] == channel[i]:
            run += 1
        if run >= 3:
            out += bytes((run + 125, channel[i])); i += run
        else:
            j = i; lit = bytearray()
            while j < n and len(lit) < 128:
                if j + 2 < n and channel[j] == channel[j + 1] == channel[j + 2]:
                    break
                lit.append(channel[j]); j += 1
            out.append(len(lit) - 1); out += lit; i = j
    return bytes(out)

def rgb_and_mask(im):
    r, g, b, a = im.split()
    # transparent pixels get black colour (the mask hides them); colour is not premultiplied
    rgb = b"".join(icns_rle(c.tobytes()) for c in (r, g, b))
    return rgb, a.tobytes()

def chunk(t, d):
    return t + struct.pack(">I", len(d) + 8) + d

body = b""
for size, (ct, mt) in ((16, (b"is32", b"s8mk")), (32, (b"il32", b"l8mk"))):
    rgb, mask = rgb_and_mask(render(size))
    body += chunk(ct, rgb) + chunk(mt, mask)
for t, s in [(b"ic11", 32), (b"ic12", 64), (b"ic07", 128), (b"ic13", 256), (b"ic08", 256), (b"ic14", 512), (b"ic09", 512), (b"ic10", 1024)]:
    body += chunk(t, png_bytes(render(s)))
open(os.path.join(OUT, "icon.icns"), "wb").write(b"icns" + struct.pack(">I", len(body) + 8) + body)
print("icons written to", os.path.abspath(OUT))
