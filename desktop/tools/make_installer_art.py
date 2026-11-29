#!/usr/bin/env python3
"""NexaTube 1.0.4 installer artwork (macOS DMG background + Windows NSIS/MSI images).

Same layout as Nexa TG Drive's DMG (owner's reference), drawn in NexaTube's own
Liquid Glass colours: near-black #07080D with teal / red / purple ambient light,
red→pink accent. Uses the app's transparent logo and its own bundled font.

    python3 desktop/tools/make_installer_art.py

Outputs (committed, referenced by src-tauri/tauri.conf.json):
  src-tauri/dmg-background.png               660x420  (window 660x420; app at (170,200),
                                                       Applications at (490,200), Finder icon 128)
  src-tauri/windows-installer/nsis-header.bmp   150x57   NSIS page header
  src-tauri/windows-installer/nsis-sidebar.bmp  164x314  NSIS Welcome/Finish sidebar
  src-tauri/windows-installer/wix-banner.bmp    493x58   MSI top banner (WiX writes black text on the left)
  src-tauri/windows-installer/wix-dialog.bmp    493x312  MSI Welcome/Finish (WiX text from x~164)
"""
import math
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

D = Path(__file__).resolve().parent.parent
TAURI = D / "src-tauri"
ICON = TAURI / "icons" / "icon-1024.png"
FONT_B = D / "src" / "fonts" / "nexa_bold.ttf"
FONT_M = D / "tools" / "assets" / "nexa_medium.ttf"  # 1.0.6: kept for the artwork only, no longer shipped in the app

BG = (7, 8, 13)          # #07080D
BG2 = (16, 12, 22)       # bottom of the gradient
TEAL = (31, 154, 166)
RED = (255, 90, 60)
PURPLE = (122, 91, 214)
ACCENT = (255, 61, 90)   # #FF3D5A
PINK = (255, 122, 156)   # #FF7A9C
BRAND = (229, 25, 31)    # #E5191F
TEXT = (255, 255, 255)
MUTED = (190, 184, 204)
PLATE = (118, 110, 140)  # Finder label plate: mid tone, readable with black OR white Finder labels
LIGHT = (246, 245, 248)

W, H = 660, 420
APP, APPS, ICON_PX = (170, 200), (490, 200), 128


def font(p, size):
    return ImageFont.truetype(str(p), size)


def lerp(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def logo(px):
    im = Image.open(ICON).convert("RGBA")
    box = im.split()[3].point(lambda v: 255 if v > 96 else 0).getbbox()
    im = im.crop(box)
    s = px / max(im.size)
    im = im.resize((max(1, round(im.width * s)), max(1, round(im.height * s))), Image.LANCZOS)
    out = Image.new("RGBA", (px, px), (0, 0, 0, 0))
    out.alpha_composite(im, ((px - im.width) // 2, (px - im.height) // 2))
    return out


def ambient(w, h, glows):
    bg = Image.new("RGB", (w, h)); d = ImageDraw.Draw(bg)
    for y in range(h):
        d.line([(0, y), (w, y)], fill=lerp(BG, BG2, y / max(h - 1, 1)))
    out = bg.convert("RGBA")
    for c, a, (x, y), r, blur in glows:
        g = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        ImageDraw.Draw(g).ellipse([x - r, y - r, x + r, y + r], fill=c + (a,))
        out.alpha_composite(g.filter(ImageFilter.GaussianBlur(blur)))
    return out


def glass_slot(out, c, ss=3):
    w, h = out.size; x, y = c
    big = Image.new("RGBA", (w * ss, h * ss), (0, 0, 0, 0))
    ImageDraw.Draw(big).rounded_rectangle([(x - 92) * ss, (y - 86) * ss, (x + 92) * ss, (y + 106) * ss], radius=26 * ss,
                                          fill=(255, 255, 255, 14), outline=(255, 255, 255, 34), width=ss)
    out.alpha_composite(big.resize((w, h), Image.LANCZOS))


def plates(out, ss=3):
    w, h = out.size
    big = Image.new("RGBA", (w * ss, h * ss), (0, 0, 0, 0)); sh = big.copy()
    d, ds = ImageDraw.Draw(big), ImageDraw.Draw(sh)
    for (x, y), pw in ((APP, 140), (APPS, 136)):
        cy, ph = y + ICON_PX // 2 + 17, 30
        b = [(x - pw / 2) * ss, (cy - ph / 2) * ss, (x + pw / 2) * ss, (cy + ph / 2) * ss]
        ds.rounded_rectangle([b[0], b[1] + 3 * ss, b[2], b[3] + 3 * ss], radius=ph / 2 * ss, fill=(0, 0, 0, 90))
        d.rounded_rectangle(b, radius=ph / 2 * ss, fill=PLATE + (255,), outline=(255, 220, 230, 110), width=ss)
    out.alpha_composite(sh.resize((w, h), Image.LANCZOS).filter(ImageFilter.GaussianBlur(4)))
    out.alpha_composite(big.resize((w, h), Image.LANCZOS))


def arrow(out, ss=4):
    w, h = out.size
    big = Image.new("RGBA", (w * ss, h * ss), (0, 0, 0, 0)); d = ImageDraw.Draw(big)
    p0, p2 = (APP[0] + 100, APP[1] - 8), (APPS[0] - 104, APPS[1] - 8)
    p1 = ((p0[0] + p2[0]) / 2, APP[1] - 72)
    bez = lambda t: ((1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * p1[0] + t * t * p2[0], (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * p1[1] + t * t * p2[1])
    n = 240; pts = [bez(i / n) for i in range(n + 1)]
    on, seg, run = True, [pts[0]], 0.0
    for i in range(1, len(pts)):
        a, b = pts[i - 1], pts[i]; run += math.dist(a, b)
        if on: seg.append(b)
        if run >= (10 if on else 7):
            if on and len(seg) > 1:
                d.line([(px * ss, py * ss) for px, py in seg], fill=lerp(ACCENT, PINK, i / n) + (240,), width=3 * ss, joint="curve")
            on, seg, run = not on, [b], 0.0
    if on and len(seg) > 1:
        d.line([(px * ss, py * ss) for px, py in seg], fill=PINK + (240,), width=3 * ss, joint="curve")
    e, q = pts[-1], bez(0.95); ang = math.atan2(e[1] - q[1], e[0] - q[0])
    for s in (-1, 1):
        a2 = ang + math.pi + s * 0.55
        d.line([(e[0] * ss, e[1] * ss), ((e[0] + 13 * math.cos(a2)) * ss, (e[1] + 13 * math.sin(a2)) * ss)], fill=PINK + (255,), width=round(3.4 * ss))
    small = big.resize((w, h), Image.LANCZOS)
    out.alpha_composite(small.filter(ImageFilter.GaussianBlur(5))); out.alpha_composite(small)


def dmg():
    out = ambient(W, H, ((PURPLE, 120, (330, 30), 220, 70), (RED, 55, (620, 400), 170, 80),
                         (TEAL, 60, (30, 390), 160, 75), (ACCENT, 40, (330, 60), 120, 60)))
    ft, fg, fh = font(FONT_B, 27), font(FONT_M, 13), font(FONT_M, 13)
    d = ImageDraw.Draw(out); title = "NexaTube"
    tw = d.textlength(title, font=ft); lp, gap, hy = 50, 12, 56
    x0 = round((W - (lp + gap + tw)) / 2)
    out.alpha_composite(logo(lp), (x0, hy - lp // 2))
    d = ImageDraw.Draw(out)
    d.text((x0 + lp + gap, hy), title, font=ft, fill=TEXT, anchor="lm")
    d.text((W / 2, hy + 36), "YouTube and YouTube Music, without ads", font=fg, fill=MUTED, anchor="mm")
    glass_slot(out, APP); glass_slot(out, APPS); arrow(out); plates(out)
    d = ImageDraw.Draw(out)
    d.text((W / 2, 352), "Drag NexaTube to Applications to install", font=fh, fill=MUTED, anchor="mm")
    return out.convert("RGB")


def nsis_header():
    w, h = 150, 57
    out = ambient(w, h, ((PURPLE, 90, (20, 28), 40, 16), (RED, 50, (150, 57), 50, 20)))
    out.alpha_composite(logo(40), (8, (h - 40) // 2))
    d = ImageDraw.Draw(out)
    d.text((54, h / 2), "NexaTube", font=font(FONT_B, 17), fill=TEXT, anchor="lm")
    return out.convert("RGB")


def side_panel(w, h, ly):
    out = ambient(w, h, ((PURPLE, 130, (82, ly + 50), 90, 34), (ACCENT, 50, (82, ly + 50), 55, 28),
                         (RED, 45, (w, h), 90, 40), (TEAL, 45, (0, h - 20), 70, 34)))
    out.alpha_composite(logo(112), ((w - 112) // 2, ly))
    d = ImageDraw.Draw(out)
    d.text((w / 2, ly + 140), "NexaTube", font=font(FONT_B, 19), fill=TEXT, anchor="mm")
    d.text((w / 2, ly + 163), "YouTube and Music,", font=font(FONT_M, 11), fill=MUTED, anchor="mm")
    d.text((w / 2, ly + 178), "without ads", font=font(FONT_M, 11), fill=MUTED, anchor="mm")
    return out


def nsis_sidebar():
    return side_panel(164, 314, 64).convert("RGB")


def wix_banner():
    w, h = 493, 58
    out = Image.new("RGBA", (w, h), LIGHT + (255,))
    nav = ambient(180, h, ((PURPLE, 100, (150, 28), 50, 18), (RED, 50, (180, 58), 40, 18)))
    mask = Image.new("L", (180, h)); md = ImageDraw.Draw(mask)
    for x in range(180): md.line([(x, 0), (x, h)], fill=round(255 * min(1.0, x / 60)))
    out.paste(nav, (w - 180, 0), mask)
    out.alpha_composite(logo(44), (w - 54, (h - 44) // 2))
    d = ImageDraw.Draw(out)
    d.text((w - 62, h / 2), "NexaTube", font=font(FONT_B, 15), fill=TEXT, anchor="rm")
    d.line([(0, h - 1), (w, h - 1)], fill=(222, 218, 228))
    return out.convert("RGB")


def wix_dialog():
    w, h = 493, 312
    out = Image.new("RGBA", (w, h), LIGHT + (255,))
    out.alpha_composite(side_panel(164, h, 58), (0, 0))
    return out.convert("RGB")


def main():
    p = TAURI / "dmg-background.png"; dmg().save(p, optimize=True); print("wrote", p)
    wo = TAURI / "windows-installer"; wo.mkdir(exist_ok=True)
    for name, fn, size in (("nsis-header.bmp", nsis_header, (150, 57)), ("nsis-sidebar.bmp", nsis_sidebar, (164, 314)),
                           ("wix-banner.bmp", wix_banner, (493, 58)), ("wix-dialog.bmp", wix_dialog, (493, 312))):
        im = fn(); assert im.size == size, (name, im.size); im.save(wo / name, format="BMP"); print("wrote", wo / name, size)


if __name__ == "__main__":
    main()
