"""Samples what the app's main thread is doing during a few everyday things and prints the functions that take the most time."""
import glob, os, re, subprocess, sys, time
sys.path.insert(0, os.path.dirname(__file__))
from perf import A, sh, tap, screen

subprocess.run(["adb", "root"], capture_output=True); time.sleep(5)
subprocess.run(["adb", "wait-for-device"])
sh("setprop dalvik.vm.dex2oat-minidebuginfo true; setprop security.perf_harden 0")
apk = glob.glob("app/build/**/*release*.apk", recursive=True)[0]
subprocess.run(["adb", "uninstall", A], capture_output=True)
print(subprocess.run(["adb", "install", "-t", apk], capture_output=True, text=True))
sh(f"cmd package compile -m speed -f {A}", 300)
screen()
w, h = map(int, re.search(r"(\d+)x(\d+)", sh("wm size")).groups())

def sample(name, seconds, act):
    pid = sh(f"pidof {A}").strip()
    p = subprocess.Popen(["adb", "shell", f"simpleperf record -p {pid} -g -e cpu-clock -f 1000 --duration {seconds} -o /data/local/tmp/p.data"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    end = time.time() + seconds
    time.sleep(1)
    while time.time() < end - 1: act()
    out = p.communicate()[0]
    print(f"##### {name}", out[-300:])
    print(f"--- {name}: threads"); print("\n".join(sh("simpleperf report -i /data/local/tmp/p.data --sort comm,tid --percent-limit 0.5").splitlines()[:30]))
    print(f"--- {name}: main thread, itself"); print("\n".join(l[:200] for l in sh(f"simpleperf report -i /data/local/tmp/p.data --tids {pid} --sort symbol --percent-limit 0.8").splitlines()[:45]))
    print(f"--- {name}: main thread, with all it calls"); print("\n".join(l[:200] for l in sh(f"simpleperf report -i /data/local/tmp/p.data --tids {pid} --children --sort symbol --percent-limit 1.5").splitlines()[:160]))
    sys.stdout.flush()

sh(f"am start -W -n {A}/.MainActivity"); time.sleep(4)
x = w // 2
if False:
    def go():
        for m in (f"{x} {h * 3 // 4} {x} {h // 4} 220", f"{w * 4 // 5} {h // 3} {w // 5} {h // 3} 220", f"{x} {h // 4} {x} {h * 3 // 4} 220"): sh("input swipe " + m); time.sleep(0.4)
    sample("templates", 14, go)
vid = re.findall(r"_id=(\d+)", sh("content query --uri content://media/external/video/media --projection _id"))[-1]
sh(f"am force-stop {A}")
sh(f"su 2000 am start -W -n {A}/.MainActivity -a android.intent.action.SEND -d content://media/external/video/media/{vid} -t video/mp4 --eu android.intent.extra.STREAM content://media/external/video/media/{vid} --grant-read-uri-permission")
time.sleep(12)
x = screen()
m = re.search(r'content-desc="Add a clip"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
if not m: raise SystemExit("no editor: " + str(re.findall(r'text="([^"]+)"', x)))
y = (int(m.group(2)) + int(m.group(4))) // 2
def drag():
    for m in (f"{w * 3 // 4} {y} {w // 6} {y} 700", f"{w // 6} {y} {w * 3 // 4} {y} 700"): sh("input swipe " + m); time.sleep(0.4)
sample("timeline", 14, drag)
tap("Play", 1)
sample("playing", 10, lambda: time.sleep(1))
