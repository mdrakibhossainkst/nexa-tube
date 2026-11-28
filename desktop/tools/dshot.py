"""Playwright screenshots of the desktop UI preview (http://127.0.0.1:1430).
External requests (thumbnails, avatars) are fetched by Python (uses the VM proxy) and fulfilled.
Usage: dshot.py OUTDIR  -> desk-<name>-<theme>.png for each scene."""
import asyncio, sys, urllib.request, os, json
from playwright.async_api import async_playwright
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True)
SCENES = json.loads(sys.argv[2]) if len(sys.argv) > 2 else [["home", "/", 9000, None]]
cache = {}
def get(url, headers):
    if url in cache: return cache[url]
    h = {k: v for k, v in headers.items() if k.lower() in ("user-agent", "accept", "range")}
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=h), timeout=25) as r:
            v = (r.status, dict(r.headers), r.read())
    except urllib.error.HTTPError as e: v = (e.code, {}, b"")
    except Exception: v = (502, {}, b"")
    if len(v[2]) < 3_000_000: cache[url] = v
    return v
async def handle(route):
    req = route.request
    if req.url.startswith("http://127.0.0.1"): return await route.continue_()
    st, hd, body = await asyncio.to_thread(get, req.url, req.headers)
    await route.fulfill(status=st, body=body, headers={"Content-Type": hd.get("Content-Type", "application/octet-stream"), "Access-Control-Allow-Origin": "*"})
async def main():
    async with async_playwright() as p:
        b = await p.chromium.launch()
        for theme in ("dark", "light"):
            ctx = await b.new_context(viewport={"width": 1440, "height": 900}, device_scale_factor=1, color_scheme=theme)
            st = {"theme": theme, "language": "en", "region": "US", "usageStats": False, "seenWhatsNew": "1.0.4", "installId": "00000000-0000-4000-a000-000000000000"}
            await ctx.add_init_script("localStorage.setItem('nexa:settings', %s)" % json.dumps(json.dumps(st)))
            await ctx.route("**/*", handle)
            pg = await ctx.new_page()
            for name, path, wait, js in SCENES:
                await pg.goto("http://127.0.0.1:1430" + path)
                await pg.wait_for_timeout(wait)
                if js:
                    await pg.evaluate(js); await pg.wait_for_timeout(4000)
                if name.startswith("watch"):  # wait until the video really plays, then show the controls
                    for _ in range(30):
                        if await pg.evaluate("(()=>{const v=document.querySelector('video');return v&&v.currentTime>2&&v.videoHeight>0})()"): break
                        await pg.wait_for_timeout(2000)
                    r = await pg.evaluate("(()=>{const r=document.querySelector('.watch .stage').getBoundingClientRect();return [r.x,r.y,r.width,r.height]})()")
                    await pg.mouse.move(r[0] + r[2] / 2, r[1] + r[3] / 3); await pg.wait_for_timeout(100)
                    await pg.mouse.move(r[0] + r[2] / 2 + 20, r[1] + r[3] / 3); await pg.wait_for_timeout(400)
                await pg.screenshot(path=f"{OUT}/desk-{name}-{theme}.png")
                print("shot", name, theme)
            await ctx.close()
        await b.close()
asyncio.run(main())
