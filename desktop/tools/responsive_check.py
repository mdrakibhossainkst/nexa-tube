"""1.0.5 responsive + Back/Forward check of the desktop UI preview (http://127.0.0.1:1430).
Usage: responsive_check.py OUTDIR  -> screenshots + a PASS/FAIL line per window size."""
import asyncio, sys, os, json, urllib.request
from playwright.async_api import async_playwright
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True)
SIZES = [(2560, 1440), (1920, 1080), (1440, 900), (1366, 768), (1280, 720), (1100, 700), (1024, 640), (900, 600), (760, 520)]
cache = {}
def get(url, headers):
    if url in cache: return cache[url]
    h = {k: v for k, v in headers.items() if k.lower() in ("user-agent", "accept", "range")}
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=h), timeout=25) as r: v = (r.status, dict(r.headers), r.read())
    except urllib.error.HTTPError as e: v = (e.code, {}, b"")
    except Exception: v = (502, {}, b"")
    if len(v[2]) < 3_000_000: cache[url] = v
    return v
async def handle(route):
    req = route.request
    if req.url.startswith("http://127.0.0.1"): return await route.continue_()
    if "googlevideo.com" in req.url: return await route.abort()  # no real playback needed for layout
    st, hd, body = await asyncio.to_thread(get, req.url, req.headers)
    await route.fulfill(status=st, body=body, headers={"Content-Type": hd.get("Content-Type", "application/octet-stream"), "Access-Control-Allow-Origin": "*"})

CLIP_JS = """(sel) => { const vw = innerWidth, vh = innerHeight; const bad = [];
  for (const el of document.querySelectorAll(sel)) { const r = el.getBoundingClientRect(); if (!r.width) continue;
    const st = el.closest('.stage'); const b = st ? st.getBoundingClientRect() : {left:0, top:0, right:vw, bottom:vh};
    if (r.left < b.left - 1 || r.right > b.right + 1 || r.left < -1 || r.right > vw + 1) bad.push((el.title || el.className) + ' ' + Math.round(r.left) + '-' + Math.round(r.right) + ' in ' + Math.round(b.left) + '-' + Math.round(b.right)); }
  const ov = document.documentElement.scrollWidth > vw + 1 ? ['page scrolls sideways ' + document.documentElement.scrollWidth] : [];
  return ov.concat(bad); }"""

async def main():
    ok_all = True
    async with async_playwright() as p:
        b = await p.chromium.launch(executable_path=os.path.expanduser("~/.cache/ms-playwright/chromium_headless_shell-1255/chrome-headless-shell-linux64/chrome-headless-shell"))
        for (w, h) in SIZES:
            ctx = await b.new_context(viewport={"width": w, "height": h}, device_scale_factor=1, color_scheme="dark")
            st = {"theme": "dark", "language": "en", "region": "US", "usageStats": False, "seenWhatsNew": "1.0.5", "installId": "00000000-0000-4000-a000-000000000000", "guideOpen": True}
            await ctx.add_init_script("localStorage.setItem('nexa:settings', %s)" % json.dumps(json.dumps(st)))
            await ctx.route("**/*", handle)
            pg = await ctx.new_page()
            await pg.goto("http://127.0.0.1:1430/"); await pg.wait_for_timeout(9000)
            probs = await pg.evaluate(CLIP_JS, ".masthead button, .guide .g-item")
            await pg.screenshot(path=f"{OUT}/home-{w}x{h}.png")
            back0 = await pg.evaluate("document.querySelectorAll('.nav-btn')[0].disabled")
            card = await pg.query_selector(".grid .card")
            nav_ok = "no card"
            if card:
                await card.click(); await pg.wait_for_timeout(3500)
                await pg.evaluate("document.querySelector('.video-park, #video-park') && 0")
                s = await pg.query_selector(".watch .stage")
                if s:
                    bb = await s.bounding_box(); await pg.mouse.move(bb["x"] + bb["width"] / 2, bb["y"] + bb["height"] / 3); await pg.wait_for_timeout(150)
                    await pg.mouse.move(bb["x"] + bb["width"] / 2 + 10, bb["y"] + bb["height"] / 3); await pg.wait_for_timeout(300)
                    probs += await pg.evaluate(CLIP_JS, ".watch .stage .ctl-row button, .masthead button")
                    fsv = await pg.evaluate("(()=>{const b=[...document.querySelectorAll('.watch .stage .pbtn')].find(x=>/Full screen/.test(x.title));if(!b)return 'missing';const r=b.getBoundingClientRect(),s=document.querySelector('.watch .stage').getBoundingClientRect();return (r.width>0&&r.right<=s.right+1&&r.bottom<=s.bottom+1&&r.bottom<=innerHeight+1)?'visible':'CLIPPED '+[r.right,s.right,r.bottom,innerHeight].map(Math.round)})()")
                    if fsv != "visible": probs.append("fullscreen button " + fsv)
                    await pg.screenshot(path=f"{OUT}/watch-{w}x{h}.png")
                    # Back -> home, Forward -> watch again
                    await pg.click(".nav-btn >> nth=0"); await pg.wait_for_timeout(800)
                    back_ok = await pg.evaluate("!document.querySelector('.watch')")
                    fwd_en = await pg.evaluate("!document.querySelectorAll('.nav-btn')[1].disabled")
                    await pg.click(".nav-btn >> nth=1"); await pg.wait_for_timeout(1200)
                    fwd_ok = await pg.evaluate("!!document.querySelector('.watch')")
                    await pg.keyboard.press("Alt+ArrowLeft"); await pg.wait_for_timeout(800)
                    alt_ok = await pg.evaluate("!document.querySelector('.watch')")
                    nav_ok = f"backDisabledAtStart={back0} back={back_ok} fwdEnabled={fwd_en} forward={fwd_ok} altLeft={alt_ok}"
                    if not (back0 and back_ok and fwd_en and fwd_ok and alt_ok): probs.append("nav " + nav_ok)
                else: probs.append("no stage")
            res = "PASS" if not probs else "FAIL"
            ok_all &= not probs
            print(f"{w}x{h} {res} {nav_ok} {probs[:6]}", flush=True)
            await ctx.close()
        await b.close()
    print("ALL PASS" if ok_all else "SOME FAIL")
asyncio.run(main())
