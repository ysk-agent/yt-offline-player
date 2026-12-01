#!/usr/bin/env bash
# Dev-server body, run INSIDE android-emulator-runner (which owns
# emulator boot reliably): seed the app, start tailcat SSH, publish
# the address, then sleep as the keep-alive. mio drives the live
# emulator over tailcat SSH for as long as this script sleeps.
set -u
PKG=dev.moriya.ytplayer
OUT=pip-lab-results
LIFETIME="${LIFETIME_MINUTES:-300}"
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
echo "seeded"

# tailcat v0.7.0 (release checksum; same binary mio runs).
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
[ -s "$TAILCAT_ADDR_FILE" ] || { echo "tailcat failed to start"; cat tailcat.log; exit 1; }

# Publish the address on a dedicated orphan branch (single file,
# force-pushed each run). The address is a rendezvous capability;
# the SSH public-key check is the actual gate.
WT=/tmp/addr-wt
git worktree remove --force "$WT" >/dev/null 2>&1 || true
rm -rf "$WT"
git worktree add --orphan -b pip-devserver-addr "$WT" >/dev/null
cp "$TAILCAT_ADDR_FILE" "$WT/tailcat-addr.txt"
git -C "$WT" add tailcat-addr.txt
git -C "$WT" -c user.name=mio -c user.email=mio@users.noreply.github.com \
  commit -q -m "devserver address for run $GITHUB_RUN_ID"
git -C "$WT" push --force origin pip-devserver-addr
git worktree remove --force "$WT" >/dev/null 2>&1 || true
echo "address published; devserver alive for ${LIFETIME} min"

sleep $(( LIFETIME * 60 ))
echo "lifetime over"
