#!/usr/bin/env bash
# Runs the tests on a connected device and collects screenshots and logs, even when a test fails.
adb logcat -c
./gradlew installDebug installDebugAndroidTest
adb shell pm grant com.androedit android.permission.POST_NOTIFICATIONS || true
adb shell am instrument -w -r com.androedit.test/androidx.test.runner.AndroidJUnitRunner | tee instrument.txt
adb logcat -d > logcat.txt
mkdir -p shots app/build/outputs/androidTest-results
adb pull /sdcard/Android/data/com.androedit/files/shots . || true
grep -hE 'AndroEdit:' logcat.txt | while read -r line; do echo "::notice title=Measured::${line##*AndroEdit: }"; done
if ! grep -q '^OK (' instrument.txt; then
  { echo '<failure'; grep -E 'INSTRUMENTATION_STATUS: (test|stack)=|^Error|Exception|FAILURES' -A5 instrument.txt | head -60; } > app/build/outputs/androidTest-results/failure.xml
  exit 1
fi
