"""Uses two versions of the app the same way and compares what the phone's main thread had to do for each picture on screen."""
import glob, re, statistics as st, subprocess, sys, time, traceback
A = "com.androedit"

def sh(cmd, t=120):
    return subprocess.run(["adb", "shell", cmd], capture_output=True, text=True, timeout=t).stdout

def screen():
    """What is on the screen, once the emulator's own complaints are out of the way."""
    for _ in range(4):
        sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml")
        x = sh("cat /sdcard/u.xml")
        m = re.search(r'text="(?:Close app|Wait)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if not m: return x
        a, b, c, d = map(int, m.groups())
        sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(2)
    return x

def tap(label, wait=1.5):
    for _ in range(6):
        x = screen()
        m = re.search(r'(?:text|content-desc)="%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(label), x)
        if m:
            a, b, c, d = map(int, m.groups())
            sh(f"input tap {(a + c) // 2} {(b + d) // 2}")
            time.sleep(wait)
            return True
        time.sleep(1)
    print("not on screen:", label, re.findall(r'text="([^"]+)"', x)[:30])
    return False

def frames(seen):
    """Main-thread milliseconds for each frame the system remembers."""
    head = None
    for line in sh(f"dumpsys gfxinfo {A} framestats").splitlines():
        if line.startswith("Flags,"): head = line.strip().strip(",").split(",")
        elif head and re.match(r"^\d+,", line):
            v = dict(zip(head, map(int, line.strip().strip(",").split(","))))
            if v["Flags"] & 1: continue  # a first frame, drawn while the window was still opening
            ms = (v["SyncQueued"] - v["HandleInputStart"]) / 1e6
            if 0 <= ms < 5000: seen[v["IntendedVsync"]] = ms

def cpu():
    pid = sh(f"pidof {A}").strip()
    f = sh(f"cat /proc/{pid}/stat").rsplit(")", 1)[1].split()
    return (int(f[11]) + int(f[12])) * 10  # ms

def swipes(moves, n):
    sh(f"dumpsys gfxinfo {A} reset")
    seen = {}
    frames(seen); old = set(seen)
    for i in range(n):
        for m in moves:
            sh(f"input swipe {m}")
            time.sleep(0.5)
            frames(seen)
    return [v for k, v in seen.items() if k not in old]

def starts(n=9):
    out = []
    for _ in range(n):
        sh(f"am force-stop {A}"); time.sleep(1)
        said = sh(f"am start -W -n {A}/.MainActivity")
        m = re.search(r"TotalTime: (\d+)", said)
        if m: out.append(int(m.group(1)))
        else: print("no start time:", said)
        time.sleep(1.5)
    return out

def summary(v):
    v = sorted(v)
    if not v: return None
    return dict(n=len(v), mid=st.median(v), p90=v[int(len(v) * .9)], p99=v[min(len(v) - 1, int(len(v) * .99))], over=100 * sum(x > 16.7 for x in v) / len(v))

def run(apk):
    r = {}
    subprocess.run(["adb", "uninstall", A], capture_output=True)
    i = subprocess.run(["adb", "install", "-t", apk], capture_output=True, text=True)
    if "Success" not in i.stdout: raise SystemExit("install: " + i.stdout + i.stderr)
    sh(f"cmd package compile --reset {A}")
    r["start, just installed"] = starts()
    # What the phone does by itself on the first night: it prepares the parts that the profile names.
    sh(f"am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE {A}/androidx.profileinstaller.ProfileInstallReceiver"); time.sleep(3)
    sh(f"cmd package compile -m speed-profile -f {A}")
    r["start, later"] = starts()
    w, h = map(int, re.search(r"(\d+)x(\d+)", sh("wm size")).groups())
    sh(f"am force-stop {A}"); sh(f"am start -W -n {A}/.MainActivity"); time.sleep(2)
    if tap("Templates", 5):
        x = w // 2
        r["templates"] = swipes([f"{x} {h * 3 // 4} {x} {h // 4} 220", f"{w * 4 // 5} {h // 3} {w // 5} {h // 3} 220", f"{x} {h // 4} {x} {h * 3 // 4} 220"], 5)
    vid = re.findall(r"_id=(\d+)", sh("content query --uri content://media/external/video/media --projection _id"))[-1]
    sh(f"am force-stop {A}")
    sh(f"am start -W -n {A}/.MainActivity -a android.intent.action.SEND -d content://media/external/video/media/{vid} -t video/mp4 --eu android.intent.extra.STREAM content://media/external/video/media/{vid} --grant-read-uri-permission")
    time.sleep(12)
    x = screen()
    m = re.search(r'content-desc="Add a clip"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    if m:
        y = (int(m.group(2)) + int(m.group(4))) // 2
        r["dragging the timeline"] = swipes([f"{w * 3 // 4} {y} {w // 6} {y} 700", f"{w * 3 // 4} {y} {w // 6} {y} 700", f"{w // 6} {y} {w * 3 // 4} {y} 700"], 4)
        if tap("Play", 2):
            c = cpu(); seen = {}; frames(seen); old = set(seen)
            t0 = time.time()
            for _ in range(4): time.sleep(1.6); frames(seen)
            r["playing"] = [v for k, v in seen.items() if k not in old]
            r["cpu while playing"] = [(cpu() - c) / (time.time() - t0) / 10]
    else: print("editor not open", re.findall(r'text="([^"]+)"', x)[:30])
    if sh(f"pidof {A}").strip() == "": print("::error title=perf::the app isn't running any more")
    return r

if __name__ == "__main__":
    old, new = (glob.glob(p + "/app/build/**/*release*.apk", recursive=True)[0] for p in sys.argv[1:3])
    print(old, new)
    screen()
    a, b = [], []
    for _ in range(2):  # in turn, so that a slow spell on this machine hits both
        a.append(run(old)); b.append(run(new))
    def join(rs):
        out = {}
        for r in rs:
            for k, v in r.items(): out.setdefault(k, []).extend(v)
        return out
    a, b = join(a), join(b)
    lines = []
    for k in b:
        if k not in a: continue
        if k.startswith("start"): lines.append(f"{k}: {st.median(a[k]):.0f} -> {st.median(b[k]):.0f} ms ({len(b[k])} starts)")
        elif k.startswith("cpu"): lines.append(f"{k}: {st.mean(a[k]):.0f}% -> {st.mean(b[k]):.0f}% of a core")
        else:
            s, t = summary(a[k]), summary(b[k])
            if s and t: lines.append(f"{k}: main thread per frame, middle {s['mid']:.1f} -> {t['mid']:.1f}, slowest tenth {s['p90']:.1f} -> {t['p90']:.1f}, slowest hundredth {s['p99']:.1f} -> {t['p99']:.1f} ms, over 16.7 ms {s['over']:.0f}% -> {t['over']:.0f}% ({s['n']} and {t['n']} frames)")
    print("::notice title=perf::" + "%0A".join(lines))
