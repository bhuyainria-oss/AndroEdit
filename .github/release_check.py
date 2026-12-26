"""Uses the release build the way a person would and looks at what moves on the screen."""
import os, re, subprocess, sys, time
sys.path.insert(0, os.path.dirname(__file__))
from perf import A, sh, tap, screen

def look():
    """A coarse grid of the screen, and its size."""
    raw = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True).stdout
    w, h = int.from_bytes(raw[0:4], "little"), int.from_bytes(raw[4:8], "little")
    px = raw[len(raw) - w * h * 4:]
    return [px[(h * j // 90 * w + w * i // 40) * 4:][:3] for j in range(12, 60) for i in range(1, 40)]

def moves(name, times=8):
    n = []
    for _ in range(times):
        a = look(); time.sleep(0.5); b = look()
        n.append(sum(max(abs(p - q) for p, q in zip(x, y)) > 6 for x, y in zip(a, b)))
    print(name, n)
    return n

bad = []
sh(f"am force-stop {A}"); sh(f"am start -W -n {A}/.MainActivity"); time.sleep(3)
list_moves = opened = None
if tap("Templates", 6):
    list_moves = moves("template list")
    if sum(x > 20 for x in list_moves) < 4: bad.append(f"the templates stand still in the list: {list_moves}")
    if tap("Photo dump", 8):
        opened = moves("template opened")
        if sum(x > 20 for x in opened) < 4: bad.append(f"the opened template stands still: {opened}")
        if not re.search("Choose clips", screen()): bad.append("the template has no way to choose clips")
    else: bad.append("the template could not be opened")
else: bad.append("no Templates tab")
if not sh(f"pidof {A}").strip(): bad.append("the app is no longer running")
log = sh("logcat -d | grep -A12 'FATAL EXCEPTION' | head -30")
if log.strip(): bad.append("crash: " + log.replace("\n", " ")[:600])
if bad: print("::error title=release templates::" + "; ".join(bad)); sys.exit(1)
print(f"::notice title=release templates::they move in the list {list_moves} and when opened {opened}")
