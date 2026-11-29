#!/usr/bin/env python3
"""Emulator smoke test for NexaTube: install, launch, walk every main screen in DARK and
LIGHT mode, play a video, grab screenshots and fail on any app crash. Usage: smoke.py <apk> <outdir>"""
import os, re, subprocess, sys, time

apk, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
PKG = "com.nexa.tube"
log = []

_lost = {"n": 0}

def _state():
    try:
        return subprocess.run(["adb", "get-state"], capture_output=True, text=True, timeout=15).stdout.strip()
    except Exception:
        return "timeout"

def _recover():
    """The emulator's adb link sometimes drops on the runner. Every adb call used to block forever
    (1.0.5 CI hung 54 min at the final `logcat -d`), so now: note it, reconnect, wait (bounded)."""
    st = _state()
    if st == "device": return True
    _lost["n"] += 1
    print(f"ADB LINK LOST (state={st!r}) - reconnecting (#{_lost['n']})", flush=True)
    for cmd in (["adb", "reconnect", "offline"], ["adb", "wait-for-device"]):
        try: subprocess.run(cmd, capture_output=True, timeout=90)
        except Exception: pass
    st = _state(); print(f"ADB after reconnect: {st!r}", flush=True)
    return st == "device"

def sh(*a, timeout=120):
    for attempt in (1, 2):
        try:
            r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
            if r.returncode == 0 or attempt == 2 or _state() == "device": return r.stdout
        except subprocess.TimeoutExpired:
            print(f"adb timeout ({timeout}s): {' '.join(a)[:80]}", flush=True)
            if attempt == 2: return b""
        if not _recover(): return b""
    return b""

def note(msg):
    print(msg, flush=True); log.append(msg)

def shot(name):
    open(os.path.join(out, name + ".png"), "wb").write(sh("exec-out", "screencap", "-p"))
    note(f"screenshot {name}")

def ui():
    sh("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    return sh("shell", "cat", "/sdcard/ui.xml").decode("utf-8", "ignore")

def tap_text(*labels):
    x = ui()
    for lab in labels:
        m = re.search(r'(?:text|content-desc)="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(lab), x)
        if m:
            a, b, c, d = map(int, m.groups())
            sh("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2))
            note(f"tapped '{lab}'"); return True
    note(f"NOT FOUND: {labels}"); return False

def alive():
    return sh("shell", "pidof", PKG).strip() != b""

def start(**extras):
    args = ["shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"]
    for k, v in extras.items(): args += ["--es", k, v]
    sh(*args)

def back(n=1):
    for _ in range(n): sh("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1)

sh("logcat", "-c")
# keep a full logcat on disk from the start, so evidence survives even if the adb link drops later
_lc = subprocess.Popen(["adb", "logcat", "-v", "time"], stdout=open(os.path.join(out, "logcat-stream.txt"), "wb"), stderr=subprocess.DEVNULL)
r = subprocess.run(["adb", "install", "-r", "-g", apk], capture_output=True, text=True)
note("install: " + (r.stdout.strip().splitlines() or ["?"])[-1] + r.stderr.strip())
start(); time.sleep(25)

# ---------------------------------------------------------------- real playback checks
def media_state():
    ms = sh("shell", "dumpsys", "media_session").decode("utf-8", "ignore")
    m = re.search(r"state=PlaybackState \{state=(\w+)\((\d+)\), position=(\d+)", ms) or re.search(r"state=PlaybackState \{state=(\w+), position=(\d+)", ms)
    if not m: return ("NONE", -1)
    g = m.groups()
    return (g[0], int(g[-1]))

def app_pos():
    """Last position the app itself logged (NexaPos, every 5 s while playing) - ground truth, unlike the
    media-session snapshot, whose position only refreshes on state changes."""
    lines = sh("logcat", "-d", "-s", "NexaPos:I").decode("utf-8", "ignore").splitlines()
    for l in reversed(lines):
        m = re.search(r"id=(\S+) pos=(\d+)", l)
        if m: return (m.group(1), int(m.group(2)))
    return (None, -1)

def check_playing(label, wait=12):
    s1 = media_state(); p1 = app_pos(); time.sleep(wait); s2 = media_state(); p2 = app_pos()
    ok = s2[0].startswith("PLAYING") or s2[0] == "3"
    adv = p2[1] - p1[1] if p1[0] == p2[0] and p1[1] >= 0 else (p2[1] if p2[1] >= 0 else -1)
    note(f"PLAYBACK {label}: session state={s2[0]}, app position {p1[1]} -> {p2[1]} ms (advanced {adv} ms in {wait} s) => {'OK' if ok and adv >= (wait - 6) * 1000 * 0.8 else 'FAIL'}")

start(nexaTheme="DARK", nexaTab="home"); time.sleep(6)
sh("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", PKG)
time.sleep(30); shot("play-01-playing"); check_playing("foreground")
# swipe UP -> fullscreen; then a swipe DOWN on the RIGHT EDGE must exit fullscreen and must NOT change volume
def music_vol():
    a = sh("shell", "dumpsys", "audio").decode("utf-8", "ignore")
    m = re.search(r"- STREAM_MUSIC:.*?Current:([^\n]*)", a, re.S)
    return m.group(1).strip() if m else "?"
sh("shell", "input", "swipe", "540", "520", "540", "160", "450"); time.sleep(4); shot("play-01b-fullscreen")
_dm = sh("shell", "dumpsys", "window", "displays").decode("utf-8", "ignore")
_r = re.search(r"mCurrentRotation=(?:ROTATION_)?(\d+)", _dm); _r = _r.group(1) if _r else "0"
note("FULLSCREEN swipe-up: landscape = %s (rotation %s)" % (_r in ("1", "3", "90", "270"), _r))
sz = sh("shell", "wm", "size").decode().split()[-1]; W, H = map(int, sz.split("x"))
dm = sh("shell", "dumpsys", "window", "displays").decode("utf-8", "ignore")
rot = re.search(r"mCurrentRotation=(?:ROTATION_)?(\d+)", dm); rot = rot.group(1) if rot else "0"
if rot in ("1", "3", "90", "270"): W, H = H, W
v1 = music_vol()
sh("shell", "input", "swipe", str(int(W * 0.9)), str(int(H * 0.2)), str(int(W * 0.9)), str(int(H * 0.85)), "300"); time.sleep(4)
v2 = music_vol(); x = ui(); shot("play-01c-fullscreen-swipe-down")
note("FULLSCREEN swipe-down (right edge): volume %s -> %s => %s; normal player back = %s" % (v1, v2, "OK" if v1 == v2 else "FAIL (volume changed)", 'text="Subscribe"' in x or 'text="Subscribed"' in x))
# swipe DOWN on the video area -> in-app mini player (Home stays visible)
sh("shell", "input", "swipe", "540", "450", "540", "1500", "250"); time.sleep(3); shot("play-02-swipe-down-mini")
x = ui(); note("after swipe-down: mini player shown = %s" % ('content-desc="Mini player"' in x and 'Home' in x))
check_playing("mini player", 8)
# leave the app (Home key) -> background play continues
sh("shell", "input", "keyevent", "KEYCODE_HOME"); time.sleep(3); check_playing("app in background", 20)
sh("shell", "cmd", "statusbar", "expand-notifications"); time.sleep(3); shot("play-06-notification-shade")
nd = sh("shell", "dumpsys", "notification", "--noredact").decode("utf-8", "ignore")
note("media notification present = %s, channel playback_v3_silent = %s, old playback_v2 still there = %s" % ("MediaStyle" in nd or "mediaSession" in nd, "playback_v3_silent" in nd, "id=playback_v2" in nd or "mId='playback_v2'" in nd))
for mch in re.finditer(r"NotificationChannel\{[^\n]*playback_v3_silent[^\n]*", nd):
    seg = mch.group(0)
    note("playback channel: vibration=%s sound=%s importance=%s" % (
        (re.search(r"mVibrationEnabled=(\w+)", seg) or re.search(r"vibration=(\w+)", seg) or [None, "?"])[1],
        (re.search(r"mSound=([^,]+)", seg) or [None, "?"])[1],
        (re.search(r"mImportance=(\d+)", seg) or [None, "?"])[1]))
    break
sh("shell", "cmd", "statusbar", "collapse"); time.sleep(1)
# lock the phone (screen off) -> keeps playing
sh("shell", "input", "keyevent", "KEYCODE_POWER"); time.sleep(3); check_playing("screen locked", 20)
sh("shell", "input", "keyevent", "KEYCODE_WAKEUP"); time.sleep(2); shot("play-07-lock-screen")
sh("shell", "wm", "dismiss-keyguard"); time.sleep(2)
start(); time.sleep(3); shot("play-03-back-in-app")
# a second, longer video in 1080p-capable quality, then back to normal walk-through
sh("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "https://www.youtube.com/watch?v=kJQP7kiw5Fk", PKG)
time.sleep(30); shot("play-04-second-video"); check_playing("second video", 15)
note("player log: " + " | ".join(sh("logcat", "-d", "-s", "NexaPlay:*").decode("utf-8", "ignore").splitlines()[-8:]))
# MP3 (1): convert a local test M4A with the exact "Download as MP3" code path (no network needed)
here = os.path.dirname(os.path.abspath(__file__))
sh("shell", "mkdir", "-p", f"/sdcard/Android/data/{PKG}/files")
sh("push", os.path.join(here, "..", "test-assets", "tone-12s.m4a"), f"/sdcard/Android/data/{PKG}/files/tone-12s.m4a")
start(nexaTestMp3File="tone-12s.m4a")
def mp3_rows(tag):
    q = sh("shell", "content", "query", "--uri", "content://media/external/audio/media", "--projection", "_display_name:_size:mime_type").decode("utf-8", "ignore")
    return "\n".join(l for l in q.splitlines() if tag in l)
rows = ""
for _ in range(24):
    time.sleep(5); rows = mp3_rows("MP3 check.mp3")
    if rows: break
lc = sh("logcat", "-d", "-s", "NexaMp3").decode("utf-8", "ignore").strip().splitlines()
note("MP3 CONVERT (local m4a): %s | %s" % (("OK " + rows.strip()) if "audio/mpeg" in rows else "FAIL", lc[-1] if lc else "no log"))
# MP3 (2): full online download as MP3 (needs YouTube to answer this runner; may be bot-checked on GitHub)
start(nexaTestMp3="jNQXAC9IVRw")
rows = ""
for _ in range(24):
    time.sleep(5); rows = mp3_rows("MP3 check jNQXAC9IVRw")
    if rows: break
shot("play-05-downloads")
note("MP3 DOWNLOAD (online): %s" % (("OK " + rows.strip()) if "audio/mpeg" in rows else "FAIL (no .mp3 after 120 s - see bot check)"))
# VIDEO downloads to the Gallery: 1080p and 720p (merged MP4 in Movies/NexaTube), with a network drop in the middle of the 1080p one
def video_rows(pat):
    q = sh("shell", "content", "query", "--uri", "content://media/external/video/media", "--projection", "_display_name:relative_path:mime_type:_size:duration").decode("utf-8", "ignore")
    return "\n".join(l for l in q.splitlines() if pat in l)
for vid, h in (("dQw4w9WgXcQ", "1080"), ("dQw4w9WgXcQ", "720")):
    start(nexaTestDownload=f"{vid}:{h}")
    if h == "1080":
        # heads-up "Download started" pop-up (logo icon), then it must leave the top of the screen by itself
        time.sleep(1.6); shot("dl-00a-headsup-started")
        nd = sh("shell", "dumpsys", "notification", "--noredact").decode("utf-8", "ignore")
        note("DOWNLOAD STARTED pop-up: alert channel = %s, title = %s" % ("download_alerts_v1" in nd, "Download started" in nd))
        time.sleep(3); shot("dl-00b-headsup-gone")
    t0 = time.time(); rows = ""; dropped = False
    for i in range(60):
        time.sleep(5)
        if h == "1080" and not dropped and i == 2:
            sh("shell", "cmd", "statusbar", "expand-notifications"); time.sleep(2); shot("dl-01-notification-progress")
            sh("shell", "cmd", "statusbar", "collapse")
            sh("shell", "svc", "wifi", "disable"); sh("shell", "svc", "data", "disable"); time.sleep(20)
            start(nexaTab="home"); time.sleep(1); shot("dl-02-network-drop")
            sh("shell", "svc", "wifi", "enable"); sh("shell", "svc", "data", "enable"); dropped = True
        rows = video_rows(f"NexaTube DL check {vid} {h}")
        if "video/mp4" in rows: break
    took = int(time.time() - t0)
    size = re.search(r"_size=(\d+)", rows); dur = re.search(r"duration=(\d+)", rows)
    note("VIDEO DOWNLOAD %sp%s: %s (%ss)" % (h, " with network drop" if h == "1080" else "",
         ("OK %s MB, duration %s ms, %s" % (round(int(size.group(1)) / 1048576, 1) if size else "?", dur.group(1) if dur else "?", "Movies/NexaTube" if "Movies/NexaTube" in rows else rows.strip()[:120])) if "video/mp4" in rows else "FAIL", took))
nd = sh("shell", "dumpsys", "notification", "--noredact").decode("utf-8", "ignore")
note("DOWNLOADED note: title present = %s; small icons = %s" % ("Downloaded:" in nd, sorted(set(re.findall(r"icon=Icon\(typ=RESOURCE pkg=%s id=(0x[0-9a-f]+)" % re.escape(PKG), nd)))))
sh("shell", "cmd", "statusbar", "expand-notifications"); time.sleep(2); shot("dl-03-notification-saved"); sh("shell", "cmd", "statusbar", "collapse")
start(nexaTab="home"); time.sleep(1); sh("shell", "am", "start", "-n", f"{PKG}/.MainActivity", "--ez", "openDownloads", "true"); time.sleep(3); shot("dl-04-downloads-screen")
sh("shell", "am", "force-stop", PKG); time.sleep(2)

# Scroll smoothness: jank % while flinging the Home feed (release build, emulator)
start(nexaTheme="DARK", nexaTab="home"); time.sleep(12)
sh("shell", "dumpsys", "gfxinfo", PKG, "reset")
for _ in range(12):
    sh("shell", "input", "swipe", "540", "1800", "540", "500", "120"); time.sleep(0.6)
for _ in range(6):
    sh("shell", "input", "swipe", "540", "600", "540", "1800", "120"); time.sleep(0.6)
gi = sh("shell", "dumpsys", "gfxinfo", PKG).decode("utf-8", "ignore")
tf = re.search(r"Total frames rendered: (\d+)", gi); jf = re.search(r"Janky frames: (\d+) \(([\d.]+)%\)", gi)
p50 = re.search(r"50th percentile: (\d+)ms", gi); p90 = re.search(r"90th percentile: (\d+)ms", gi)
note("JANK Home scroll: frames %s, janky %s (%s%%), p50 %s ms, p90 %s ms" % (tf.group(1) if tf else "?", jf.group(1) if jf else "?", jf.group(2) if jf else "?", p50.group(1) if p50 else "?", p90.group(1) if p90 else "?"))
sh("shell", "am", "force-stop", PKG); time.sleep(2)

for mode in ("DARK", "LIGHT"):
    m = mode.lower()
    start(nexaTheme=mode, nexaTab="home"); time.sleep(14)
    shot(f"{m}-01-home")
    if mode == "DARK":
        x = ui(); order = [lab for lab in ("Home", "Shorts", "Music", "Subs", "Library") if f'content-desc="{lab}"' in x]
        pos = {lab: int(re.search(r'content-desc="%s"[^>]*bounds="\[(\d+)' % lab, x).group(1)) for lab in order}
        note("TAB ORDER left->right: %s" % " , ".join(sorted(pos, key=pos.get)))
    for tab, name in (("Shorts", "02-shorts"), ("Music", "03-music"), ("Subs", "04-subs"), ("Library", "05-library")):
        tap_text(tab); time.sleep(10 if tab != "Library" else 4)
        if tab == "Music" and 'content-desc="Mini player"' in ui():
            # a Short that YouTube refused on this runner (bot check) leaves a "Couldn't play" mini player: close it for clean shots
            tap_text("Close"); time.sleep(2)
        shot(f"{m}-{name}")
        if tab == "Library":
            for _ in range(4): sh("shell", "input", "swipe", "540", "1700", "540", "500", "200"); time.sleep(0.7)
            time.sleep(1.5); shot(f"{m}-05c-library-end")
            note(f"{m} library YouTube account card = %s" % ('content-desc="YouTube account card"' in ui()))
    tap_text("Settings"); time.sleep(4); shot(f"{m}-06-settings")
    sh("shell", "input", "swipe", "540", "1900", "540", "600", "400"); time.sleep(2); shot(f"{m}-06b-settings")
    for _ in range(8):
        if 'text="Clear cache"' in ui(): break
        sh("shell", "input", "swipe", "540", "1900", "540", "1100", "400"); time.sleep(1)
    sh("shell", "input", "swipe", "540", "1500", "540", "900", "400"); time.sleep(1.5)
    note(f"{m} settings storage row = %s" % ('text="Clear cache"' in ui())); shot(f"{m}-06c-settings-storage")
    for _ in range(6):
        if re.search(r'text="About"', ui()): break
        sh("shell", "input", "swipe", "540", "1900", "540", "700", "400"); time.sleep(1)
    tap_text("About"); time.sleep(4); shot(f"{m}-07-about")
    back(2)
    start(nexaTab="home"); time.sleep(2)
    # top bar must swallow taps: tapping its empty middle must not open a video behind it
    sh("shell", "input", "tap", "430", "150"); time.sleep(3)
    note(f"{m} TOP BAR tap-through: %s" % ("FAIL (player opened)" if ('text="Subscribe"' in ui() or 'text="Subscribed"' in ui()) else "OK (nothing opened)"))
    shot(f"{m}-01b-topbar-tap")
    tap_text("Search"); time.sleep(2)
    sh("shell", "input", "text", "lofi%smusic"); sh("shell", "input", "keyevent", "KEYCODE_ENTER"); time.sleep(10)
    shot(f"{m}-08-search")
    back(2)
    sh("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "https://www.youtube.com/watch?v=jNQXAC9IVRw", PKG)
    time.sleep(25); shot(f"{m}-09-player")
    sh("shell", "input", "tap", "540", "420"); time.sleep(1); shot(f"{m}-09c-player-controls")
    # player gear (top-right glass button on the video) -> settings sheet -> Quality page with "Auto"
    # a tap on the video toggles the controls, so only tap it when the gear is not on screen
    if 'content-desc="Settings"' not in ui(): sh("shell", "input", "tap", "540", "420"); time.sleep(1.2)
    tap_text("Settings"); time.sleep(4)
    note("player settings sheet open = %s" % ('text="Speed"' in ui()))
    shot(f"{m}-09d-player-settings")
    if tap_text("Quality"): time.sleep(2.5); shot(f"{m}-09e-player-quality")
    back(); time.sleep(1)
    sh("shell", "input", "swipe", "540", "1800", "540", "1100", "300"); time.sleep(2); shot(f"{m}-09b-player-related")
    # 1.0.6: comments card under the video + comments sheet (read-only: the runner is not signed in)
    note(f"{m} comments card on screen = %s" % ('content-desc="Comments"' in ui()))
    sh("shell", "am", "start", "-n", f"{PKG}/.MainActivity", "--ez", "openComments", "true"); time.sleep(8)
    x = ui(); note(f"{m} comments sheet open = %s, sign-in prompt = %s" % ('content-desc="Comments sheet"' in x, "Sign in with Google to comment" in x))
    shot(f"{m}-09f-comments-sheet")
    sh("shell", "input", "swipe", "540", "1900", "540", "900", "300"); time.sleep(4); shot(f"{m}-09g-comments-scrolled")
    back(); time.sleep(1.5)
    sh("shell", "input", "swipe", "540", "1700", "540", "1100", "300"); time.sleep(2)
    note(f"{m} comments card after closing sheet = %s" % ('content-desc="Comments"' in ui())); shot(f"{m}-09h-comments-card")
    ms = sh("shell", "dumpsys", "media_session").decode("utf-8", "ignore")
    note(f"{m} media session states: %s" % re.findall(r"state=PlaybackState \{state=(\w+)", ms))
    back(); time.sleep(2); shot(f"{m}-10-miniplayer")
    sh("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "https://music.youtube.com/watch?v=kJQP7kiw5Fk", PKG)
    time.sleep(20); shot(f"{m}-11-music-player")
    back(); time.sleep(1)

# Optional Bengali UI: same screens once in each theme, to check the Bengali text renders cleanly.
for mode in ("DARK", "LIGHT"):
    m = mode.lower()
    start(nexaTheme=mode, nexaLang="bn", nexaTab="home"); time.sleep(10); shot(f"bn-{m}-01-home")
    tap_text("মিউজিক"); time.sleep(6); shot(f"bn-{m}-03-music")
    tap_text("লাইব্রেরি"); time.sleep(3); shot(f"bn-{m}-05-library")
    tap_text("সেটিংস"); time.sleep(3); shot(f"bn-{m}-06-settings")
    back(1)
    sh("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "https://www.youtube.com/watch?v=jNQXAC9IVRw", PKG)
    time.sleep(15); shot(f"bn-{m}-09-player"); back(1)
start(nexaLang="en", nexaTheme="SYSTEM", nexaTab="home"); time.sleep(3)

# launcher icon at real size: home screen app drawer
sh("shell", "input", "keyevent", "KEYCODE_HOME"); time.sleep(2)
sh("shell", "input", "swipe", "540", "1900", "540", "500", "300"); time.sleep(3); shot("launcher-app-drawer")
sh("shell", "input", "keyevent", "KEYCODE_HOME"); time.sleep(1)

# 1.0.3: NO vibration when videos / Shorts / music start. The emulator records every vibration request.
vib = sh("shell", "dumpsys", "vibrator_manager").decode("utf-8", "ignore") + sh("shell", "dumpsys", "vibrator").decode("utf-8", "ignore")
open(os.path.join(out, "vibrator.txt"), "w").write(vib)
vib_app = [l for l in vib.splitlines() if PKG in l]
nd_all = sh("shell", "dumpsys", "notification", "--noredact").decode("utf-8", "ignore")
open(os.path.join(out, "notification.txt"), "w").write(nd_all)
note("VIBRATION requests from NexaTube during the whole test: %d %s" % (len(vib_app), "OK" if not vib_app else "FAIL: " + " | ".join(vib_app[:5])))
logcat = sh("logcat", "-d", timeout=90).decode("utf-8", "ignore")
try: _lc.terminate()
except Exception: pass
if not logcat.strip():   # adb gone: fall back to the streamed copy
    logcat = open(os.path.join(out, "logcat-stream.txt"), "rb").read().decode("utf-8", "ignore")
note("adb link lost during test: %d time(s)" % _lost["n"])
open(os.path.join(out, "logcat.txt"), "w").write(logcat)
crashes = [l for l in logcat.splitlines() if "FATAL EXCEPTION" in l or ("AndroidRuntime" in l and PKG in l)]
anr = "ANR in " + PKG in logcat
note("still running at end: %s" % alive())
note("crash lines: %d, ANR: %s" % (len(crashes), anr))
open(os.path.join(out, "result.txt"), "w").write("\n".join(log) + "\n")
if crashes:
    idx = logcat.find("FATAL EXCEPTION")
    print(logcat[idx: idx + 4000])
sys.exit(1 if crashes or anr else 0)
