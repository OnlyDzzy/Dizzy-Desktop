#!/usr/bin/env bash
# Debug build, landscape ARM64 emulator, Debian already installed.
set -euo pipefail
adb=("${ANDROID_HOME:?}/platform-tools/adb" -s "${1:?emulator serial}")
out=${2:?screenshot directory}
mkdir -p "$out"
pkg=dev.onlydzzy.dizzydesktop
xml=$(mktemp)
trap 'rm -f -- "$xml"' EXIT
dump() {
    "${adb[@]}" shell uiautomator dump /data/local/tmp/dizzy-firefox.xml >/dev/null
    "${adb[@]}" exec-out cat /data/local/tmp/dizzy-firefox.xml > "$xml"
}
bounds() {
    local value
    value=$(xmllint --xpath "string((//node[$1 and @enabled='true'])[1]/@bounds)" "$xml")
    [[ -n $value ]] || return 1
    read -r l t r b <<< "$(tr '[],' '   ' <<< "$value")"
}
tap() {
    bounds "@text='$1'"
    "${adb[@]}" shell input tap "$(((l+r)/2))" "$(((t+b)/2))"
}
"${adb[@]}" shell am start -W -n "$pkg/.MainActivity" >/dev/null
dump
tap 'Firefox ESR'
for attempt in {1..100}; do
    sleep 2
    dump || continue
    bounds "@text='URL'" && break
done
bounds "@text='URL'"
"${adb[@]}" shell pidof firefox-esr
sleep 18
tap EN
sleep 1
bounds "@content-desc='Графическое окно Debian'"
"${adb[@]}" shell input tap "$(((l+r)/2))" "$((t+(b-t)*44/100))"
"${adb[@]}" shell input text Ghbdtn
sleep 2
if "${adb[@]}" shell dumpsys input_method | grep "mInputShown=true" >/dev/null; then
    "${adb[@]}" shell input keyevent BACK
    sleep 1
fi
"${adb[@]}" exec-out screencap -p > "$out/firefox-ru.png"
dump
tap Назад
sleep 4
if "${adb[@]}" shell pidof firefox-esr libfoxproot.so; then exit 1; fi
if "${adb[@]}" shell run-as "$pkg" ls cache | grep -q '^wl-'; then exit 1; fi
echo 'Firefox started and stopped. Check firefox-ru.png for Привет.'
