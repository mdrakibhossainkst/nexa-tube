#!/usr/bin/env python3
"""Emulator smoke test for NexaTube: install, launch, walk the tabs, play a video,
grab screenshots and fail on any app crash. Usage: smoke.py <apk> <outdir>"""
import os, re, subprocess, sys, time

apk, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
PKG = "com.nexa.tube"
log = []

def sh(*a, check=False):
    r = subprocess.run(["adb", *a], capture_output=True)
    return r.stdout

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

sh("logcat", "-c")
r = subprocess.run(["adb", "install", "-r", "-g", apk], capture_output=True, text=True)
note("install: " + (r.stdout.strip().splitlines() or ["?"])[-1] + r.stderr.strip())
sh("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity")
time.sleep(25)
shot("01-home")
note("home alive: %s" % alive())
for i, labels in enumerate([("শর্টস", "Shorts"), ("মিউজিক", "Music"), ("লাইব্রেরি", "Library"), ("হোম", "Home")]):
    tap_text(*labels); time.sleep(12); shot(f"0{i+2}-{labels[1].lower()}")
tap_text("সেটিংস", "Settings"); time.sleep(4); shot("06-settings")
sh("shell", "input", "swipe", "540", "1900", "540", "500", "400"); time.sleep(2)
sh("shell", "input", "swipe", "540", "1900", "540", "500", "400"); time.sleep(2)
sh("shell", "input", "swipe", "540", "1900", "540", "500", "400"); time.sleep(2)
tap_text("অ্যাপ সম্পর্কে", "About"); time.sleep(4); shot("07-about")
sh("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1)
sh("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(1)
# play a video through a shared YouTube link (same path the user takes from the YouTube share sheet)
sh("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "https://www.youtube.com/watch?v=jNQXAC9IVRw", PKG)
time.sleep(30)
shot("08-player")
ms = sh("shell", "dumpsys", "media_session").decode("utf-8", "ignore")
state = re.findall(r"state=PlaybackState \{state=(\w+)", ms)
note("media session states: %s" % state)
sh("shell", "input", "keyevent", "KEYCODE_BACK"); time.sleep(3)
shot("09-miniplayer")
sh("shell", "input", "keyevent", "KEYCODE_HOME"); time.sleep(6)
shot("10-after-home-pip-or-background")
ms2 = sh("shell", "dumpsys", "media_session").decode("utf-8", "ignore")
note("media session after HOME: %s" % re.findall(r"state=PlaybackState \{state=(\w+)", ms2))
sh("shell", "am", "start", "-n", f"{PKG}/.MainActivity"); time.sleep(4)
# search
tap_text("খুঁজুন", "Search"); time.sleep(2)
sh("shell", "input", "text", "bangla%sgaan"); sh("shell", "input", "keyevent", "KEYCODE_ENTER"); time.sleep(12)
shot("11-search")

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
