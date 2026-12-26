#!/usr/bin/env bash
# Runs each device test on its own, so that one stuck test cannot hide the others.
# "[perf]" in a commit message compares the speed of this version with an earlier one instead.
[[ "$MESSAGE" == *"[perf]"* || "$MESSAGE" == *"[profile]"* ]] && exec bash .github/perf.sh
[[ "$MESSAGE" == *"[wait"* ]] && exec bash .github/waiting.sh
APP=com.androedit
OUT=app/build/outputs/androidTest-results
mkdir -p shots "$OUT"
# The emulator needs only its own kind of native code.
if ! ./gradlew installDebug installDebugAndroidTest -Pandroid.injected.build.abi=x86_64 > install.log 2>&1; then
  detail=$(grep -E '^e: |error:|What went wrong|INSTALL_|Exception' -A2 install.log | head -40 | cut -c1-300)
  detail=${detail//'%'/'%25'}; detail=${detail//$'\n'/'%0A'}
  echo "::error title=install::$detail"
  exit 1
fi
adb shell pm grant $APP android.permission.POST_NOTIFICATIONS || true
# The emulator's own launcher sometimes stops responding, and its dialog would cover the app.
adb shell settings put global hide_error_dialogs 1
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1
failed=0
summary=""
: > logcat.txt
[[ "$MESSAGE" == *"[only "* ]] && REPEAT="1 2 3" || REPEAT=1
for again in $REPEAT; do for full in StudioTest#{editorTools,overlayFollowsItsKeyframes,greenScreenDisappears,peopleAreCutOut,curvesFreezesAndZooms,sixtyFramesStaySixty,noiseIsReduced,captionsAreWritten,templatesRender,templatePreviewsMove,draftsSurviveDeletedOriginals} \
  PowerTest#{everyPanelOpens,newColoursMasksAndCuts,coloursFollowLive,shortThingsCanBeDragged,filmstripsMatch,shakeIsTakenOut,slowMotionGetsNewFrames,somethingIsFollowed,toolScreensOpen,photoTools,photoScreens,trimAndDuration,voicesSingingAndBeats,textIsReadAloud,fontsTilesAndBackups} \
  DeviceTest#{soundIsMixedAndKept,facesAreFound,screens,wholeJourney,quickToolsWork,removesALogoFromAMovingShot,removesALogoFromADancer,movingMarksAndDarkStarts,cutsAreCopiedWithoutLoss,exportsAFullProject}; do
  t=${full#*#}
  [[ "$MESSAGE" == *"[only "* && "$MESSAGE" != *"[only $t]"* ]] && continue
  adb logcat -c
  began=$SECONDS
  timeout 420 adb shell am instrument -w -r -e class $APP.$full $APP.test/androidx.test.runner.AndroidJUnitRunner > "$OUT/$t.txt" 2>&1
  code=$?
  took=$((SECONDS - began))
  if grep -q '^OK (' "$OUT/$t.txt"; then
    summary+="$t ok ${took}s; "
    echo "::notice title=$t::passed in ${took}s. $(adb logcat -d | grep -oE 'AndroEdit: .*' | sort -u | tr '\n' ' ')"
  else
    failed=1
    summary+="$t FAILED ${took}s; "
    if [ $code = 124 ]; then
      pid=$(adb shell pidof $APP | tr -d '\r')
      adb shell "kill -3 $pid" || true
      sleep 4
    fi
    adb logcat -d > "$OUT/$t.log"
    detail=$( (grep -hE 'stack=' -A4 "$OUT/$t.txt"; grep -hoE 'AndroEdit: .*' "$OUT/$t.log" | grep -vE 'blank after|: +at |cut off' | sort -u; grep -hE ' [EW] AndroEdit *: ' "$OUT/$t.log" | cut -c32- | head -14; grep -hE ' (CompositionPlayer|AudioTrack|AudioFlinger|PlaybackVideo[A-Za-z]*) *: ' "$OUT/$t.log" | cut -c20- | head -30; grep -hoE 'AndroEdit: .*' "$OUT/$t.log" | grep -vE 'blank after|: +at |cut off' | sort -u; grep -hE ' (CompositionPlayer|PlaybackVideoGraphWrapper|DefaultVideoFrameProcessor|SurfaceView|FinalShader[A-Za-z]*): ' "$OUT/$t.log" | cut -c20- | head -28; grep -hE 'FATAL EXCEPTION| E (Transformer|CompositionPlayer|ExoPlayer|GlUtil|GlProgram|VFP)' -A10 "$OUT/$t.log") | head -60 | cut -c1-420)
    [ -z "$detail" ] && detail=$(tail -25 "$OUT/$t.log" | cut -c1-240)
    detail=${detail//'%'/'%25'}; detail=${detail//$'\r'/}; detail=${detail//$'\n'/'%0A'}
    echo "::error title=$t (exit $code, ${took}s)::$detail"
    adb shell am force-stop $APP
  fi
  adb logcat -d >> logcat.txt
done; done
adb pull /sdcard/Android/data/$APP/files/shots . || true
echo "::warning title=all tests::$summary"
[[ "$MESSAGE" == *"[only "* && "$MESSAGE" != *"[release]"* ]] && exit $failed
# The release build is shrunk, which can break things the debug build doesn't show: open it on a real video.
./gradlew assembleRelease || exit 1
adb uninstall $APP >/dev/null
adb install app/build/outputs/apk/release/app-release.apk || failed=1
id=$(adb shell content query --uri content://media/external/video/media --projection _id | grep -oE '_id=[0-9]+' | tail -1 | cut -d= -f2)
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1
adb logcat -c
adb shell am start -W -n $APP/.MainActivity -a android.intent.action.SEND -d content://media/external/video/media/$id -t video/mp4 --eu android.intent.extra.STREAM content://media/external/video/media/$id --grant-read-uri-permission
sleep 12
adb logcat -d > "$OUT/release.log"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
ready=$(adb shell cat /sdcard/ui.xml | grep -c 'text="Export"')
if adb shell pidof $APP >/dev/null && ! grep -q "FATAL EXCEPTION" "$OUT/release.log" && [ "$ready" -gt 0 ]; then
  echo "::warning title=release build::opened a video in the editor"
else
  failed=1
  detail=$( (grep -A14 'FATAL EXCEPTION' "$OUT/release.log"; echo "On screen: $(adb shell cat /sdcard/ui.xml | grep -oE 'text="[^"]+"' | tr '\n' ' ')"; grep -E ' (AndroEdit|CompositionPlayer|ActivityTaskManager) *: ' "$OUT/release.log" | cut -c32- | tail -25) | head -45 | cut -c1-250)
  detail=${detail//'%'/'%25'}; detail=${detail//$'\r'/}; detail=${detail//$'\n'/'%0A'}
  echo "::error title=release build (video $id, ready $ready)::$detail"
fi
# The shrunk build again, in real time: templates move in the list, and one plays in full when it is opened.
for a in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $a 1; done
python3 .github/release_check.py || failed=1
exit $failed
