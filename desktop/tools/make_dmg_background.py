#!/usr/bin/env python3
"""NexaTube 1.0.5 macOS DMG background (owner-approved red design, made a little lighter).

Layout = the owner's Nexa TG Drive DMG screenshot: logo + name + tagline at the top, two glass
tiles (app / Applications) with label pills, a dashed arrow between them, and the hint line at the
bottom. Only the names, the logo and the colours differ (NexaTube red/white on a dark red-black).

    python3 desktop/tools/make_dmg_background.py [preview.png]

Outputs (used by the dmgbuild step in .github/workflows/desktop.yml):
  src-tauri/dmg/dmg-background.png      660x420   (Finder window 660x420)
  src-tauri/dmg/dmg-background@2x.png   1320x840  (Retina; dmgbuild joins both into one TIFF)
Finder icon size 128, app icon centre (170,200), Applications centre (490,200): Finder draws the
icon labels itself, just below the icons, which lands them inside the label pills.
"""
import math, sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

D = Path(__file__).resolve().parent.parent
OUT = D / "src-tauri" / "dmg"
FONT = D / "src" / "fonts" / "nexa_semibold.ttf"
MARK = D / "tools" / "assets" / "nexatube_mark.png"  # 1.0.6: full-size mark kept for artwork, the app ships a small WebP
W, H = 660, 420
APP, APPS = (170, 200), (490, 200)

# 1.0.5: lighter than the approved 1.0.5 draft (base 14,8,10 / glow alpha 150 & 90) — a small step, not drastic
BASE = (30, 15, 19)
GLOW_TOP = ((214, 34, 44), 175)
GLOW_CORNER = ((168, 22, 32), 115)
RED = (255, 59, 59)


def make(S):
    w, h = W * S, H * S
    im = Image.new("RGBA", (w, h), BASE + (255,))
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0)); g = ImageDraw.Draw(glow)
    (c, a) = GLOW_TOP; g.ellipse([w * 0.18, -h * 0.45, w * 0.82, h * 0.42], fill=c + (a,))
    (c, a) = GLOW_CORNER
    g.ellipse([-w * 0.25, h * 0.70, w * 0.30, h * 1.35], fill=c + (a,))
    g.ellipse([w * 0.70, h * 0.70, w * 1.25, h * 1.35], fill=c + (a,))
    im.alpha_composite(glow.filter(ImageFilter.GaussianBlur(110 * S / 2)))
    d = ImageDraw.Draw(im)
    f_title = ImageFont.truetype(str(FONT), 30 * S)
    f_tag = ImageFont.truetype(str(FONT), 13 * S)
    f_hint = ImageFont.truetype(str(FONT), 13 * S)
    # title: logo mark + "NexaTube"
    mark = Image.open(MARK).convert("RGBA"); bb = mark.getbbox(); mark = mark.crop(bb)
    mh = 40 * S; mark = mark.resize((round(mark.width * mh / mark.height), mh), Image.LANCZOS)
    tw = d.textlength("NexaTube", font=f_title); gap = 10 * S
    x0 = (w - (mark.width + gap + tw)) / 2; cy = 66 * S
    im.alpha_composite(mark, (round(x0), round(cy - mh / 2)))
    d.text((x0 + mark.width + gap, cy), "NexaTube", font=f_title, fill=(255, 255, 255, 255), anchor="lm")
    d.text((w / 2, 100 * S), "YouTube and YouTube Music, without ads", font=f_tag, fill=(236, 214, 218, 255), anchor="mm")
    # glass tiles + label pills
    tiles = Image.new("RGBA", (w, h), (0, 0, 0, 0)); t = ImageDraw.Draw(tiles)
    for cx in (APP[0], APPS[0]):
        t.rounded_rectangle([(cx - 92) * S, 115 * S, (cx + 92) * S, 305 * S], radius=22 * S, fill=(255, 255, 255, 18), outline=(255, 255, 255, 44), width=S)
        t.rounded_rectangle([(cx - 68) * S, 265 * S, (cx + 68) * S, 295 * S], radius=15 * S, fill=(255, 255, 255, 50))
    im.alpha_composite(tiles)
    # dashed arc arrow
    pts = []
    for i in range(41):
        u = i / 40; x = 270 + 120 * u; y = 215 - 34 * math.sin(math.pi * u) + 6 * u
        pts.append((x * S, y * S))
    for i in range(0, 40, 3):
        d.line([pts[i], pts[min(i + 2, 40)]], fill=RED + (255,), width=3 * S)
    ex, ey = pts[-1]; px, py = pts[-4]; ang = math.atan2(ey - py, ex - px)
    for s in (-1, 1):
        a2 = ang + math.pi + s * 0.5
        d.line([(ex, ey), (ex + 11 * S * math.cos(a2), ey + 11 * S * math.sin(a2))], fill=RED + (255,), width=3 * S)
    d.text((w / 2, 375 * S), "Drag NexaTube to Applications to install", font=f_hint, fill=(232, 220, 223, 255), anchor="mm")
    return im.convert("RGB")


def preview(bg2x, path):
    """What Finder shows (window chrome, icons and labels drawn here only for the preview)."""
    S = 2; bar = 28 * S
    win = Image.new("RGB", (W * S, H * S + bar), (36, 36, 40)); win.paste(bg2x, (0, bar))
    d = ImageDraw.Draw(win)
    for i, col in enumerate([(255, 95, 87), (254, 188, 46), (40, 200, 64)]):
        d.ellipse([(14 + i * 20) * S, 8 * S, (26 + i * 20) * S, 20 * S], fill=col)
    f = ImageFont.truetype(str(FONT), 13 * S)
    d.text((W * S / 2, bar / 2), "NexaTube", font=f, fill=(225, 225, 230), anchor="mm")
    icon = Image.open(D / "src-tauri" / "icons" / "icon-1024.png").convert("RGBA").resize((128 * S, 128 * S), Image.LANCZOS)
    win.paste(icon, ((APP[0] - 64) * S, bar + (APP[1] - 64) * S), icon)
    fx, fy = (APPS[0] - 56) * S, bar + (APPS[1] - 46) * S
    d.rounded_rectangle([fx, fy, fx + 46 * S, fy + 20 * S], radius=5 * S, fill=(84, 160, 230))
    d.rounded_rectangle([fx, fy + 10 * S, fx + 112 * S, fy + 92 * S], radius=8 * S, fill=(120, 190, 246))
    fl = ImageFont.truetype(str(FONT), 13 * S)
    for (cx, cy), label in ((APP, "NexaTube"), (APPS, "Applications")):
        d.text((cx * S, bar + 280 * S), label, font=fl, fill=(255, 255, 255), anchor="mm")
    win.save(path)


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    one, two = make(1), make(2)
    one.save(OUT / "dmg-background.png"); two.save(OUT / "dmg-background@2x.png")
    print("wrote", OUT / "dmg-background.png", one.size, OUT / "dmg-background@2x.png", two.size)
    if len(sys.argv) > 1:
        preview(two, sys.argv[1]); print("preview", sys.argv[1])
