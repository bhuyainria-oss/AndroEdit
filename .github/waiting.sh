#!/usr/bin/env bash
# Measures in this version and in an earlier one how long results take to show, on the same emulator, in turn.
OLD=bdcc6b3
A=com.androedit
fail() { echo "::error title=waiting::$1"; exit 1; }
sudo apt-get install -y ffmpeg >/dev/null 2>&1
ffmpeg -loglevel error -y -f lavfi -i "testsrc2=s=1920x1080:r=30:d=40" -f lavfi -i "sine=f=300:d=40" -c:v libx264 -preset veryfast -b:v 6M -g 30 -pix_fmt yuv420p -c:a aac perf.mp4 || fail "no video"
[[ "$MESSAGE" == *"[wait new]"* ]] || git fetch --depth 300 origin main >/dev/null 2>&1
[[ "$MESSAGE" == *"[wait new]"* ]] || git worktree add old $OLD >/dev/null 2>&1 || fail "no old version"
[ -d old ] && cp app/src/androidTest/java/com/androedit/SpeedTest.kt old/app/src/androidTest/java/com/androedit/
for d in . old; do
  [ -d $d ] || continue
  (cd $d && ./gradlew assembleDebug assembleDebugAndroidTest -Pandroid.injected.build.abi=x86_64 > build.log 2>&1) || fail "$d: $(grep -E '^e: |wrong' -A2 $d/build.log | head -20 | tr '\n' ' ')"
done
./gradlew --stop >/dev/null 2>&1; sleep 15
adb shell settings put global hide_error_dialogs 1
adb push perf.mp4 /data/local/tmp/perf.mp4 >/dev/null; adb shell chmod 644 /data/local/tmp/perf.mp4
said=""
# "[wait]" compares twice; "[wait new]" only looks at this version.
for d in $([[ "$MESSAGE" == *"[wait new]"* ]] && echo . || echo old . old .); do
  adb uninstall $A >/dev/null 2>&1; adb uninstall $A.test >/dev/null 2>&1
  for k in debug androidTest; do
    f=$(find $d/app/build -name "*.apk" -not -path "*/old/*" | grep -i "$k" | { [ $k = debug ] && grep -vi androidTest || cat; } | head -1)
    adb install -t "$f" | grep -q Success || fail "couldn't install $f"
  done
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1
  adb logcat -c
  timeout 420 adb shell am instrument -w -r -e class $A.SpeedTest $A.test/androidx.test.runner.AndroidJUnitRunner > out.txt 2>&1
  said+="== $([ $d = . ] && echo new || echo 3.3)%0A$(adb logcat -d | grep -oE 'speed .*' | tr '\n' '~' | sed 's/~/%0A/g')$(grep -q '^OK (' out.txt || grep -A3 'stack=' out.txt | head -5 | tr '\n' ' ')%0A"
done
echo "::notice title=waiting::$said"
