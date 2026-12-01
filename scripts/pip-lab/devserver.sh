#!/usr/bin/env bash
# Dev-server setup inside a long-lived Actions job (pip-devserver.yml):
# install + seed the app on the already-booted emulator, then start
# tailcat serving its built-in SSH, gated by mio's public key only.
# The tailcat address is written to tailcat-addr.txt (uploaded as an
# artifact); it is a rendezvous capability only — the SSH key is the
# actual gate. This script exits; the workflow's keep-alive step
# holds the job (and the background emulator + tailcat) alive.
set -u
PKG=dev.moriya.ytplayer
OUT=pip-lab-results
mkdir -p "$OUT"

adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 3; done
adb shell svc power stayon true >/dev/null 2>&1 || true
adb shell wm dismiss-keyguard >/dev/null 2>&1 || true

adb install -r app/build/outputs/apk/debug/app-debug.apk

[ -f "$OUT/pip-test.mp4" ] || { echo "seed video missing"; exit 1; }
adb shell mkdir -p "/sdcard/Movies/YT Offline"
adb push "$OUT/pip-test.mp4" "/sdcard/Movies/YT Offline/pip-test.mp4"
adb reboot
adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 3; done
sleep 5
adb shell pm grant "$PKG" android.permission.READ_MEDIA_VIDEO || true
echo "seeded; media rows:"
adb shell content query --uri content://media/external/video/media \
  --projection _id:relative_path || true

# tailcat v0.7.0 (checksum from the release, same binary mio runs).
curl -sL -o /tmp/tailcat.tgz \
  https://github.com/tailscale/tailcat/releases/download/v0.7.0/tailcat_0.7.0_linux_amd64.tar.gz
echo "23c0b1887a5ec422f0d18a9c52b4f5357815febdaae738a1eb54036d10bd9ee6  /tmp/tailcat.tgz" | sha256sum -c -
tar -xzf /tmp/tailcat.tgz -C /tmp
chmod +x /tmp/tailcat

MIO_PUBKEY="ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIEc7bh0eN3H1a4JZFdMXlmXvB0/DY/zEfbrkA+ayLEHr hatch"
export TAILCAT_ADDR_FILE="$GITHUB_WORKSPACE/tailcat-addr.txt"
nohup /tmp/tailcat serve --full-address \
  --ssh-authorized-keys="$MIO_PUBKEY" ssh \
  > tailcat.log 2>&1 &
for _ in $(seq 1 30); do [ -s "$TAILCAT_ADDR_FILE" ] && break; sleep 2; done
echo "tailcat address file:"
cat "$TAILCAT_ADDR_FILE" || { echo "tailcat failed to start"; cat tailcat.log; exit 1; }
echo "devserver ready"
