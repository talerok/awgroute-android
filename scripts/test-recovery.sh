#!/usr/bin/env bash
# Run only on a disposable emulator with the test-peer.sh profile connected.
set -euo pipefail
stage="${1:?Pass the directory printed by scripts/test-peer.sh}"
[[ "${ANDROID_SERIAL:-}" == emulator-* && -f "$stage/Wake.conf" && -x "$stage/peer" ]]
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
request() {
    adb shell 'printf "GET / HTTP/1.0\r\n\r\n" | timeout -s KILL 5 nc 10.55.0.1 8080' | grep -F 'AwgRoute wake OK'
}
interface() {
    adb shell ip link | awk '/^[0-9]+: tun[0-9]+:/ {print $1, $2; n++} END {if(n!=1)exit 1}'
}
restore() {
    adb shell 'dumpsys deviceidle unforce; input keyevent 224; wm dismiss-keyguard; dumpsys battery reset'
}
verify() {
    for attempt in {1..10}; do
        if request; then
            [[ "$(interface)" == "$initial" ]] || { echo "TUN replaced"; return 1; }
            return 0
        fi
        sleep 2
    done
    return 1
}
initial="$(interface)"
request
echo "Connected through $initial"
deep="$(adb shell dumpsys deviceidle enabled deep | tr -d '\r')"
cleanup() {
    restore
    if [[ "$deep" == 0 ]]; then adb shell dumpsys deviceidle disable deep; fi
}
trap cleanup EXIT
adb shell dumpsys deviceidle enable deep
adb shell 'input keyevent HOME; dumpsys battery unplug; input keyevent 223; sleep 2; dumpsys deviceidle force-idle'
adb shell dumpsys deviceidle get deep | grep -w IDLE
touch "$stage/expire"
sleep 11
restore
sleep 10
verify
echo 'Doze recovery passed'
adb shell input keyevent 223
touch "$stage/expire"
sleep 93
restore
sleep 10
verify
request
request
echo 'Long lock recovery passed'
