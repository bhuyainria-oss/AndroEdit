#!/usr/bin/env bash
# Builds an earlier version next to this one, then uses both the same way on the same emulator.
OLD=bdcc6b3
A=com.androedit
fail() { echo "::error title=perf::$1"; exit 1; }
sudo apt-get install -y ffmpeg >/dev/null 2>&1
ffmpeg -loglevel error -y -f lavfi -i "testsrc2=s=1920x1080:r=30:d=40" -f lavfi -i "sine=f=300:d=40" -c:v libx264 -preset veryfast -b:v 6M -g 30 -pix_fmt yuv420p -c:a aac perf.mp4 || fail "no video"
# "[profile]" shows where the time goes instead, with readable names.
[[ "$MESSAGE" == *"[profile]"* ]] && echo "-dontobfuscate" >> app/proguard-rules.pro
./gradlew assembleRelease -Pandroid.injected.build.abi=x86_64 > new.log 2>&1 || fail "$(grep -E '^e: |wrong' -A2 new.log | head -20 | tr '\n' ' ')"
if [[ "$MESSAGE" != *"[profile]"* ]]; then
git fetch --depth 300 origin main >/dev/null 2>&1
git worktree add old "$OLD" >/dev/null 2>&1 || fail "no old version"
cp local.properties old/ 2>/dev/null
(cd old && ./gradlew assembleRelease -Pandroid.injected.build.abi=x86_64 > ../old.log 2>&1) || fail "old: $(grep -E '^e: |wrong' -A2 old.log | head -20 | tr '\n' ' ')"
fi
adb shell settings put global hide_error_dialogs 1
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 1; done
adb push perf.mp4 /sdcard/Movies/perf.mp4 >/dev/null
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Movies/perf.mp4 >/dev/null 2>&1
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null 2>&1
sleep 4
# The build tools would otherwise compete with the app for the processor.
./gradlew --stop >/dev/null 2>&1; sleep 20
if [[ "$MESSAGE" == *"[profile]"* ]]; then python3 .github/profile_app.py; exit; fi
python3 .github/perf.py old . 2> perf.err || fail "measuring failed: $(tail -5 perf.err | tr '\n' ' ')"
