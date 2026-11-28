"""Desktop icons for NexaTube from the owner's transparent logo, laid out EXACTLY like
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

# ICO: same sizes as Nexa TG Drive's icon.ico (16, 24, 32, 48, 64, 256), PNG entries.
sizes = [16, 24, 32, 48, 64, 256]
data = [png_bytes(render(s)) for s in sizes]
off = 6 + 16 * len(sizes)
ico = struct.pack("<HHH", 0, 1, len(sizes))
for s, d in zip(sizes, data):
    ico += struct.pack("<BBBBHHII", s % 256, s % 256, 0, 0, 1, 32, len(d), off); off += len(d)
ico += b"".join(data)
open(os.path.join(OUT, "icon.ico"), "wb").write(ico)

# ICNS: same entries as Nexa TG Drive's icon.icns (16…512 @1x and @2x), PNG data.
types = [(b"icp4", 16), (b"ic11", 32), (b"icp5", 32), (b"ic12", 64), (b"ic07", 128), (b"ic13", 256),
         (b"ic08", 256), (b"ic14", 512), (b"ic09", 512), (b"ic10", 1024)]
body = b""
for t, s in types:
    d = png_bytes(render(s)); body += t + struct.pack(">I", len(d) + 8) + d
open(os.path.join(OUT, "icon.icns"), "wb").write(b"icns" + struct.pack(">I", len(body) + 8) + body)
print("icons written to", os.path.abspath(OUT))
