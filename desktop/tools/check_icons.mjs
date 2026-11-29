#!/usr/bin/env node
// 1.0.6 (C3): automatic icon check, run by `npm run build` on every CI build (Windows, Mac, Linux).
// Fails the build when an app icon is wrong, so the garbled Mac title-bar logo of 1.0.5 cannot
// come back. Checks:
//   icon.icns  - every standard slot present (is32+s8mk 16, il32+l8mk 32, ic11, ic12, ic07, ic13,
//                ic08, ic14, ic09, ic10), NO icp4/icp5/icp6 (PNG in those slots is drawn as garbage),
//                RLE of is32/il32 decodes to exactly w*h*3 bytes, masks are w*h bytes, PNG slots
//                have the right width/height and are not blank.
//   icon.ico   - 16, 20, 24, 32, 40, 48, 64, 256 present with the right dimensions (BMP or PNG).
//   PNGs       - 32x32, 64x64, 128x128, 128x128@2x, icon.png (512) and the Square*/StoreLogo files.
// Usage: node tools/check_icons.mjs [icons-dir | file.icns ...]
import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const errors = [];
const fail = (m) => errors.push(m);

function pngInfo(buf) {
  if (buf.length < 33 || buf.readUInt32BE(0) !== 0x89504e47 || buf.toString("latin1", 12, 16) !== "IHDR") return null;
  return { w: buf.readUInt32BE(16), h: buf.readUInt32BE(20), bitDepth: buf[24], colorType: buf[25] };
}

/** Decodes an RGBA 8-bit PNG enough to tell whether it has any visible pixel. */
function pngHasPixels(buf) {
  const info = pngInfo(buf); if (!info) return false;
  if (info.colorType !== 6 || info.bitDepth !== 8) return true; // other layouts: dims check only
  const idat = []; let o = 8;
  while (o < buf.length) { const n = buf.readUInt32BE(o); const t = buf.toString("latin1", o + 4, o + 8); if (t === "IDAT") idat.push(buf.subarray(o + 8, o + 8 + n)); o += 12 + n; }
  const raw = zlib.inflateSync(Buffer.concat(idat)); const stride = info.w * 4 + 1;
  // unfiltered alpha is not exact for filtered rows, but any non-zero byte in the data means "not blank"
  for (let y = 0; y < info.h; y++) for (let x = 1; x < stride; x++) if (raw[y * stride + x]) return true;
  return false;
}

function unrle(data, expect) {
  const out = []; let i = 0;
  while (i < data.length && out.length < expect) {
    const c = data[i++];
    if (c < 128) { for (let k = 0; k <= c; k++) out.push(data[i++]); }
    else { const n = c - 125, v = data[i++]; for (let k = 0; k < n; k++) out.push(v); }
  }
  return { out, used: i };
}

export function checkIcns(file) {
  const b = fs.readFileSync(file); const name = path.basename(file);
  if (b.toString("latin1", 0, 4) !== "icns") return fail(`${name}: not an icns file`);
  if (b.readUInt32BE(4) !== b.length) fail(`${name}: header length ${b.readUInt32BE(4)} != file size ${b.length}`);
  const slots = new Map(); let o = 8;
  while (o + 8 <= b.length) {
    const t = b.toString("latin1", o, o + 4), n = b.readUInt32BE(o + 4);
    if (n < 8 || o + n > b.length) { fail(`${name}: broken chunk ${t} at ${o}`); break; }
    slots.set(t, b.subarray(o + 8, o + n)); o += n;
  }
  for (const bad of ["icp4", "icp5", "icp6"]) if (slots.has(bad)) fail(`${name}: has ${bad} (PNG in this small slot is drawn as garbage on macOS)`);
  const rgb = { is32: [16, "s8mk"], il32: [32, "l8mk"] };
  for (const [t, [s, m]] of Object.entries(rgb)) {
    const d = slots.get(t); if (!d) { fail(`${name}: missing ${t} (${s} px)`); continue; }
    if (d.subarray(0, 4).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47]))) { fail(`${name}: ${t} holds PNG data`); continue; }
    const px = s * s; let raw = d;
    if (d.length !== px * 3) { const r = unrle(d, px * 3); if (r.out.length !== px * 3 || r.used !== d.length) fail(`${name}: ${t} RLE decodes to ${r.out.length} bytes (want ${px * 3}), used ${r.used}/${d.length}`); raw = Buffer.from(r.out); }
    const mk = slots.get(m); if (!mk) fail(`${name}: missing ${m}`);
    else if (mk.length !== px) fail(`${name}: ${m} is ${mk.length} bytes (want ${px})`);
    else if (!mk.some((v) => v > 0)) fail(`${name}: ${m} is empty (icon would be invisible)`);
    if (raw.length === px * 3 && mk && mk.length === px) {
      let vis = 0; for (let i = 0; i < px; i++) if (mk[i] > 128 && (raw[i] || raw[px + i] || raw[2 * px + i])) vis++;
      if (vis < px * 0.15) fail(`${name}: ${t} has almost no visible coloured pixels (${vis})`);
    }
  }
  const png = { ic11: 32, ic12: 64, ic07: 128, ic13: 256, ic08: 256, ic14: 512, ic09: 512, ic10: 1024 };
  for (const [t, s] of Object.entries(png)) {
    const d = slots.get(t); if (!d) { fail(`${name}: missing ${t} (${s} px)`); continue; }
    const i = pngInfo(d); if (!i) { fail(`${name}: ${t} is not PNG`); continue; }
    if (i.w !== s || i.h !== s) fail(`${name}: ${t} is ${i.w}x${i.h}, want ${s}x${s}`);
    if (!pngHasPixels(d)) fail(`${name}: ${t} is blank`);
  }
  return [...slots.keys()];
}

export function checkIco(file) {
  const b = fs.readFileSync(file); const name = path.basename(file);
  if (b.readUInt16LE(0) !== 0 || b.readUInt16LE(2) !== 1) return fail(`${name}: not an ico file`);
  const n = b.readUInt16LE(4); const have = new Set();
  for (let k = 0; k < n; k++) {
    const e = 6 + 16 * k; const w = b[e] || 256, h = b[e + 1] || 256; const len = b.readUInt32LE(e + 8), off = b.readUInt32LE(e + 12);
    if (off + len > b.length) { fail(`${name}: entry ${w}x${h} runs past the end of the file`); continue; }
    const d = b.subarray(off, off + len); const p = pngInfo(d);
    let rw, rh;
    if (p) { rw = p.w; rh = p.h; }
    else { if (d.readUInt32LE(0) !== 40) { fail(`${name}: entry ${w}x${h} is neither PNG nor BMP`); continue; } rw = d.readInt32LE(4); rh = d.readInt32LE(8) / 2; if (d.readUInt16LE(14) !== 32) fail(`${name}: BMP ${w}x${h} is not 32-bit`); const need = 40 + rw * rh * 4 + Math.ceil(rw / 32) * 4 * rh; if (len < need) fail(`${name}: BMP ${w}x${h} too short (${len} < ${need})`); }
    if (rw !== w || rh !== h) fail(`${name}: directory says ${w}x${h} but the picture is ${rw}x${rh}`);
    have.add(w);
  }
  for (const s of [16, 20, 24, 32, 40, 48, 64, 256]) if (!have.has(s)) fail(`${name}: missing ${s}x${s}`);
  return [...have];
}

function checkPng(file, s) {
  if (!fs.existsSync(file)) return fail(`missing ${path.basename(file)}`);
  const d = fs.readFileSync(file); const i = pngInfo(d);
  if (!i) return fail(`${path.basename(file)}: not PNG`);
  if (i.w !== s || i.h !== s) fail(`${path.basename(file)}: ${i.w}x${i.h}, want ${s}x${s}`);
  if (!pngHasPixels(d)) fail(`${path.basename(file)}: blank`);
}

const args = process.argv.slice(2);
if (args.length && args.every((a) => a.endsWith(".icns"))) {
  for (const a of args) console.log(path.basename(a), "slots:", checkIcns(a).join(" "));
} else {
  const dir = args[0] ?? path.join(here, "..", "src-tauri", "icons");
  console.log("icon.icns slots:", (checkIcns(path.join(dir, "icon.icns")) ?? []).join(" "));
  console.log("icon.ico sizes:", (checkIco(path.join(dir, "icon.ico")) ?? []).join(" "));
  const pngs = { "32x32.png": 32, "64x64.png": 64, "128x128.png": 128, "128x128@2x.png": 256, "icon.png": 512, "icon-1024.png": 1024,
    "Square30x30Logo.png": 30, "Square44x44Logo.png": 44, "Square71x71Logo.png": 71, "Square89x89Logo.png": 89, "Square107x107Logo.png": 107,
    "Square142x142Logo.png": 142, "Square150x150Logo.png": 150, "Square284x284Logo.png": 284, "Square310x310Logo.png": 310, "StoreLogo.png": 50 };
  for (const [f, s] of Object.entries(pngs)) checkPng(path.join(dir, f), s);
}
if (errors.length) { console.error("ICON CHECK FAILED:\n  " + errors.join("\n  ")); process.exit(1); }
console.log("Icon check OK");
