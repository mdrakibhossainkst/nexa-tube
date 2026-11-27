#!/usr/bin/env python3
"""Emulator smoke test for NexaTube: install, launch, walk every main screen in DARK and
LIGHT mode, play a video, grab screenshots and fail on any app crash. Usage: smoke.py <apk> <outdir>"""
import os, re, subprocess, sys, time

apk, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
PKG = "com.nexa.tube"
log = []

def sh(*a):
    return subprocess.run(["adb", *a], capture_output=True).stdout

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
r = subprocess.run(["adb", "install", "-r", "-g", apk], capture_output=True, text=True)
note("install: " + (r.stdout.strip().splitlines() or ["?"])[-1] + r.stderr.strip())
start(); time.sleep(25)

for mode in ("DARK", "LIGHT"):
    m = mode.lower()
    start(nexaTheme=mode, nexaTab="home"); time.sleep(14)
    shot(f"{m}-01-home")
    for tab, name in (("Shorts", "02-shorts"), ("Music", "03-music"), ("Subs", "04-subs"), ("Library", "05-library")):
        tap_text(tab); time.sleep(10 if tab != "Library" else 4); shot(f"{m}-{name}")
    tap_text("Settings"); time.sleep(4); shot(f"{m}-06-settings")
    sh("shell", "input", "swipe", "540", "1900", "540", "600", "400"); time.sleep(2); shot(f"{m}-06b-settings")
    for _ in range(6):
        if re.search(r'text="About"', ui()): break
        sh("shell", "input", "swipe", "540", "1900", "540", "700", "400"); time.sleep(1)
    tap_text("About"); time.sleep(4); shot(f"{m}-07-about")
    back(2)
    start(nexaTab="home"); time.sleep(2)
    tap_text("Search"); time.sleep(2)
    sh("shell", "input", "text", "lofi%smusic"); sh("shell", "input", "keyevent", "KEYCODE_ENTER"); time.sleep(10)
    shot(f"{m}-08-search")
    back(2)
    sh("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "https://www.youtube.com/watch?v=jNQXAC9IVRw", PKG)
    time.sleep(25); shot(f"{m}-09-player")
    sh("shell", "input", "swipe", "540", "1800", "540", "1100", "300"); time.sleep(2); shot(f"{m}-09b-player-related")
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

logcat = sh("logcat", "-d").decode("utf-8", "ignore")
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
