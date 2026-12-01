#!/usr/bin/env bash
# PiP lab scenarios on a throwaway emulator (see pip-lab.yml).
# Verdicts come from the app's own YtPip log lines
# (onPictureInPictureModeChanged / enterPipNow result), not from
# screenshots. logcat -c is used freely here: this is a synthetic
# device whose only purpose is per-rep isolation, not Yosuke's
# real device (where clearing is forbidden).
set -u
PKG=dev.moriya.ytplayer
OUT=pip-lab-results
REPS="${REPS:-2}"
SCENARIOS="${SCENARIOS:-S1,S4}"
mkdir -p "$OUT"
SUMMARY="$OUT/summary.txt"
: > "$SUMMARY"

note() { echo "$*" | tee -a "$SUMMARY"; }

adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 3; done
adb shell svc power stayon true >/dev/null 2>&1 || true
adb shell wm dismiss-keyguard >/dev/null 2>&1 || true

# Install first: the permission grant below silently fails for a
# package that does not exist yet (run 1 root cause).
adb install -r app/build/outputs/apk/debug/app-debug.apk | tee -a "$SUMMARY"

# --- seed one test video into Movies/YT Offline -------------------
# The workflow generates the video on the host (ffmpeg is not in
# the emulator-runner environment's default PATH guarantee); fall
# back to generating here if it is missing.
if [ ! -f "$OUT/pip-test.mp4" ]; then
  ffmpeg -v error -y \
    -f lavfi -i testsrc2=duration=60:size=854x480:rate=20 \
    -f lavfi -i sine=frequency=440:duration=60 \
    -c:v libx264 -pix_fmt yuv420p -preset veryfast -crf 30 -c:a aac -shortest "$OUT/pip-test.mp4" \
    || note "seed_fail: ffmpeg could not generate the test video"
fi
[ -f "$OUT/pip-test.mp4" ] || { note "seed_fail: pip-test.mp4 missing"; note "done (aborted)"; cat "$SUMMARY"; exit 0; }
adb shell mkdir -p "/sdcard/Movies/YT Offline"
adb push "$OUT/pip-test.mp4" "/sdcard/Movies/YT Offline/pip-test.mp4"
adb shell ls -l "/sdcard/Movies/YT Offline/" | tee -a "$SUMMARY"
# MediaStore indexes external storage at boot; reboot once so the
# seeded file is guaranteed to be in the library.
adb reboot
adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 3; done
sleep 5
adb shell pm grant "$PKG" android.permission.READ_MEDIA_VIDEO >/dev/null 2>&1 || true
adb shell content query --uri content://media/external/video/media \
  --projection _id:relative_path > "$OUT/media-query.txt" 2>&1 || true

MEDIA_ID="$(grep 'Movies/YT Offline' "$OUT/media-query.txt" 2>/dev/null \
  | grep -o '_id=[0-9]*' | head -1 | cut -d= -f2)"
note "media_id=${MEDIA_ID:-unknown}"

top_activity() { adb shell dumpsys activity activities 2>/dev/null | grep -m1 -E "topResumedActivity|mResumedActivity"; }

wait_player() { # 0 if PlayerActivity reaches the foreground
  for _ in $(seq 1 20); do
    adb shell dumpsys activity activities 2>/dev/null | grep -m1 "topResumedActivity" | grep -q PlayerActivity && return 0
    sleep 1
  done
  return 1
}

tap_by_label() { # $1 = text/content-desc substring
  adb shell uiautomator dump /sdcard/dump.xml >/dev/null 2>&1
  adb pull /sdcard/dump.xml "$OUT/dump.xml" >/dev/null 2>&1
  coords="$(python3 scripts/pip-lab/tap_finder.py "$1" "$OUT/dump.xml" 2>/dev/null)" || return 1
  adb shell input tap $coords
}

# Fresh start: library -> tap the seeded video -> player foreground.
start_player() {
  adb shell am force-stop "$PKG"
  adb logcat -c
  adb shell am start -n "$PKG/.MainActivity" >/dev/null
  sleep 3
  # Belt and braces: if the media permission dialog is up despite
  # the grant, allow it (run 1 showed the dialog blocking the list).
  if tap_by_label "Allow all"; then sleep 2; fi
  # Run 3: S1 (first launches after the seeding reboot) failed
  # while identical S4 launches ~40 s later succeeded, with the
  # permission granted and the file present throughout. The row
  # simply appears late on a cold post-reboot emulator, so poll
  # for it instead of assuming fixed sleeps are enough.
  local found=1
  for _ in $(seq 1 12); do
    if tap_by_label "pip-test"; then found=0; break; fi
    sleep 5
  done
  if [ "$found" -ne 0 ]; then
    # Run 2: the library rendered but showed 0 videos while the
    # shell-side MediaStore query saw the row. Try the library's
    # own refresh button once, then capture diagnostics that
    # separate permission state from MediaStore visibility.
    tap_by_label "更新" || true
    sleep 3
    tap_by_label "pip-test" || {
      note "setup_fail: video row not found"
      adb shell dumpsys package "$PKG" > "$OUT/diag-package.txt" 2>&1
      adb shell cmd appops get "$PKG" > "$OUT/diag-appops.txt" 2>&1
      adb shell "ls -lR '/sdcard/Movies'" > "$OUT/diag-ls.txt" 2>&1
      adb logcat -d > "$OUT/diag-logcat.txt" 2>&1
      return 1
    }
  fi
  wait_player || { note "setup_fail: PlayerActivity not foreground"; return 1; }
  sleep 4 # let playback start and pipContext arrive
  return 0
}

# Direct PlayerActivity launch (no library visit in this process):
# approximates the "library task is gone" condition behind S3.
start_player_direct() {
  [ -n "${MEDIA_ID:-}" ] || { note "setup_fail: no media id for direct launch"; return 1; }
  adb shell am force-stop "$PKG"
  adb logcat -c
  adb shell am start -n "$PKG/.PlayerActivity" \
    --el dev.moriya.ytplayer.extra.START_ID "$MEDIA_ID" \
    --ela dev.moriya.ytplayer.extra.QUEUE_IDS "$MEDIA_ID" >/dev/null
  wait_player || { note "setup_fail: direct PlayerActivity not foreground"; return 1; }
  sleep 4
  return 0
}

check_pip() { # $1 = tag; verdict from the app's PiP callback log
  local tag="$1"
  sleep 3
  adb logcat -d -s YtPip > "$OUT/${tag}-ytpip.log" 2>/dev/null
  adb shell dumpsys activity activities > "$OUT/${tag}-activities.txt" 2>/dev/null
  adb exec-out screencap -p > "$OUT/${tag}.png" 2>/dev/null
  if grep -q "onPictureInPictureModeChanged: inPip=true" "$OUT/${tag}-ytpip.log"; then
    note "$tag verdict=PIP_OK enter=$(grep -m1 'enterPipNow: result=' "$OUT/${tag}-ytpip.log" || echo n/a)"
    return 0
  fi
  note "$tag verdict=PIP_FAIL enter=$(grep -m1 'enterPipNow: result=' "$OUT/${tag}-ytpip.log" || echo n/a) back=$(grep -m1 'backToLibrary' "$OUT/${tag}-ytpip.log" || echo n/a)"
  return 1
}

run_s1() { # play -> BACK (the reported path)
  local i tag
  for i in $(seq 1 "$REPS"); do
    tag="S1-rep$i"
    start_player || { note "$tag verdict=SETUP_FAIL"; continue; }
    adb shell input keyevent KEYCODE_BACK
    check_pip "$tag" || true
  done
}

run_s4() { # play -> PiP button (control)
  local i tag
  for i in $(seq 1 "$REPS"); do
    tag="S4-rep$i"
    start_player || { note "$tag verdict=SETUP_FAIL"; continue; }
    tap_by_label "PiP" || { note "$tag verdict=SETUP_FAIL (PiP button not found)"; continue; }
    check_pip "$tag" || true
  done
}

run_s2() { # play -> HOME (PiP via auto-enter) -> reopen player -> BACK
  local i tag
  for i in $(seq 1 "$REPS"); do
    tag="S2-rep$i"
    start_player || { note "$tag verdict=SETUP_FAIL"; continue; }
    adb shell input keyevent KEYCODE_HOME
    check_pip "${tag}-home" || true
    adb shell am start -n "$PKG/.PlayerActivity" >/dev/null
    wait_player || { note "$tag verdict=SETUP_FAIL (reopen)"; continue; }
    sleep 3
    adb shell input keyevent KEYCODE_BACK
    check_pip "$tag" || true
  done
}

run_s3() { # player launched without the library -> BACK
  local i tag
  for i in $(seq 1 "$REPS"); do
    tag="S3-rep$i"
    start_player_direct || { note "$tag verdict=SETUP_FAIL"; continue; }
    adb shell input keyevent KEYCODE_BACK
    check_pip "$tag" || true
    grep -m1 "topResumedActivity" "$OUT/${tag}-activities.txt" | sed "s/^/$tag top: /" >> "$SUMMARY" || true
  done
}

IFS=',' read -ra LIST <<< "$SCENARIOS"
for s in "${LIST[@]}"; do
  case "$s" in
    S1) run_s1 ;;
    S2) run_s2 ;;
    S3) run_s3 ;;
    S4) run_s4 ;;
    *) note "unknown scenario $s" ;;
  esac
done

note "done scenarios=$SCENARIOS reps=$REPS"
cat "$SUMMARY"
