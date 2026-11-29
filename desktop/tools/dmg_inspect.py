#!/usr/bin/env python3
"""Inspect a macOS .dmg without a Mac: decompress the UDIF image and look for the Finder layout
(.DS_Store with icvp/bwsp/Iloc records) and the .background image; 1.0.6: also checks the volume icon and
the app icon (.icns slots). Usage: dmg_inspect.py file.dmg [outdir-to-save-the-icns]"""
import plistlib, struct, sys, zlib, bz2
def image(path):
    d = open(path, "rb").read()
    k = d[-512:]; assert k[:4] == b"koly", "not a UDIF dmg"
    xoff, xlen = struct.unpack(">QQ", k[0xD8:0xE8])
    pl = plistlib.loads(d[xoff:xoff + xlen])
    out = bytearray()
    for blk in pl["resource-fork"]["blkx"]:
        m = blk["Data"]; n = struct.unpack(">I", m[200:204])[0]
        for i in range(n):
            t, _c, sec, cnt, off, ln = struct.unpack(">IIQQQQ", m[204 + 40 * i:244 + 40 * i])
            if t == 0x80000005: out += zlib.decompress(d[off:off + ln])
            elif t == 0x80000006: out += bz2.decompress(d[off:off + ln])
            elif t == 1: out += d[off:off + ln]
            elif t in (0, 2): out += b"\0" * (cnt * 512)
            elif t == 0xFFFFFFFF: break
            elif t == 0x7FFFFFFE: pass
            else: raise SystemExit(f"unsupported chunk type {t:#x}")
    return bytes(out)
img = image(sys.argv[1])
u16 = lambda s: s.encode("utf-16-be")
checks = {
    ".DS_Store file name": u16(".DS_Store") in img,
    ".background folder name": u16(".background") in img,
    "DS_Store header (Bud1)": b"\x00\x00\x00\x01Bud1" in img,
    "icon view settings (icvp)": b"icvp" in img,
    "window settings (bwsp)": b"bwsp" in img,
    "icon positions (Iloc)": b"Iloc" in img,
    "background image ref (backgroundImageAlias)": b"backgroundImageAlias" in img,
    "PNG data present": b"\x89PNG\r\n\x1a\n" in img,
    "TIFF data present": (b"MM\x00*" in img) or (b"II*\x00" in img),
}
for k, v in checks.items(): print(("OK   " if v else "MISSING ") + k)
print("image bytes:", len(img))
ok = all(checks[k] for k in ("DS_Store header (Bud1)", "icon view settings (icvp)", "icon positions (Iloc)", "background image ref (backgroundImageAlias)"))

# 1.0.6: the icons inside the DMG (.VolumeIcon.icns = the disk icon / title-bar icon, and
# NexaTube.app/Contents/Resources/icon.icns = the app icon). Every icns found in the image is
# parsed: Apple's standard slots must be there and the 16/32 px pictures must NOT be PNG in
# icp4/icp5 (macOS draws those as garbage - the 1.0.5 title-bar bug).
NEED_PNG = {"ic11": 32, "ic12": 64, "ic07": 128, "ic13": 256, "ic08": 256, "ic14": 512, "ic09": 512, "ic10": 1024}
def icns_problems(b):
    sl, o, bad = {}, 8, []
    while o + 8 <= len(b):
        t = b[o:o + 4].decode("latin1"); n = struct.unpack(">I", b[o + 4:o + 8])[0]
        if n < 8: bad.append(f"broken chunk {t}"); break
        sl[t] = b[o + 8:o + n]; o += n
    for t in ("icp4", "icp5", "icp6"):
        if t in sl: bad.append(f"has {t}")
    for t, m, s in (("is32", "s8mk", 16), ("il32", "l8mk", 32)):
        if t not in sl or m not in sl: bad.append(f"missing {t}/{m}"); continue
        if sl[t][:4] == b"\x89PNG": bad.append(f"{t} is PNG")
        if len(sl[m]) != s * s: bad.append(f"{m} is {len(sl[m])} bytes")
        d, out, i = sl[t], 0, 0
        if len(d) != s * s * 3:
            while i < len(d):
                c = d[i]; i += 1
                if c < 128: out += c + 1; i += c + 1
                else: out += c - 125; i += 1
            if out != s * s * 3: bad.append(f"{t} RLE decodes to {out} bytes")
    for t, s in NEED_PNG.items():
        d = sl.get(t)
        if not d: bad.append(f"missing {t}"); continue
        if d[:8] != b"\x89PNG\r\n\x1a\n": bad.append(f"{t} not PNG"); continue
        w, h = struct.unpack(">II", d[16:24])
        if (w, h) != (s, s): bad.append(f"{t} is {w}x{h}")
    return sorted(sl), bad
found = []
pos = img.find(b"icns")
while pos >= 0:
    if pos + 8 <= len(img):
        n = struct.unpack(">I", img[pos + 4:pos + 8])[0]
        if 1000 < n < 20_000_000 and pos + n <= len(img) and img[pos + 8:pos + 12] in (b"is32", b"icp4", b"ic11", b"ic12", b"ic07", b"TOC ", b"ic08", b"il32", b"icp5", b"ic10", b"ic13", b"ic14", b"ic09", b"info"):
            found.append(img[pos:pos + n])
    pos = img.find(b"icns", pos + 4)
print("OK   " if u16(".VolumeIcon.icns") in img else "MISSING ", ".VolumeIcon.icns file name")
ok = ok and u16(".VolumeIcon.icns") in img
print(f"icns files found in the image: {len(found)}")
if len(found) < 2:
    print("MISSING  expected at least 2 icns files (.VolumeIcon.icns + the app's icon.icns)"); ok = False
for k, b in enumerate(found):
    slots, bad = icns_problems(b)
    print(("OK   " if not bad else "BAD  ") + f"icns #{k + 1} ({len(b)} bytes) slots: {' '.join(slots)}" + (f"  problems: {bad}" if bad else ""))
    if bad: ok = False
if len(sys.argv) > 2:  # save them for a look (dmg_inspect.py file.dmg outdir)
    import os; os.makedirs(sys.argv[2], exist_ok=True)
    for k, b in enumerate(found): open(os.path.join(sys.argv[2], f"dmg-icns-{k + 1}.icns"), "wb").write(b)
sys.exit(0 if ok else 1)
