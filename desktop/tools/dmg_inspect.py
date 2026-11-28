#!/usr/bin/env python3
"""Inspect a macOS .dmg without a Mac: decompress the UDIF image and look for the Finder layout
(.DS_Store with icvp/bwsp/Iloc records) and the .background image. Usage: dmg_inspect.py file.dmg"""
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
sys.exit(0 if all(checks[k] for k in ("DS_Store header (Bud1)", "icon view settings (icvp)", "icon positions (Iloc)", "background image ref (backgroundImageAlias)")) else 1)
