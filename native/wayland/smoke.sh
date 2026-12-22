#!/usr/bin/env bash
set -euo pipefail

serial=${1:?usage: bash native/wayland/smoke.sh EMULATOR_SERIAL [SCREENSHOT_DIRECTORY]}
adb=("${ANDROID_HOME:?}/platform-tools/adb" -s "$serial")
package=dev.onlydzzy.dizzydesktop
xml=$(mktemp)
trap 'rm -f -- "$xml"' EXIT

dump_ui() {
    for attempt in 1 2 3; do
        if "${adb[@]}" shell uiautomator dump /data/local/tmp/dizzy-wayland-smoke.xml >/dev/null &&
            "${adb[@]}" exec-out cat /data/local/tmp/dizzy-wayland-smoke.xml > "$xml" &&
            xmllint --noout "$xml"; then
            return 0
        fi
    done
    return 1
}

tap_node() {
    local bounds x1 y1 x2 y2
    bounds=$(xmllint --xpath "string((//node[$1 and @enabled='true'])[1]/@bounds)" "$xml")
    [[ -n "$bounds" ]] || { printf 'Button missing: %s\n' "$1" >&2; return 1; }
    read -r x1 y1 x2 y2 <<< "$(tr '[],' '   ' <<< "$bounds")"
    "${adb[@]}" shell input tap "$(((x1+x2)/2))" "$(((y1+y2)/2))"
}

tap() { tap_node "@text='$1'"; }

assert_text() {
    if [[ $(xmllint --xpath "boolean(//node[@text='$1'])" "$xml") != true ]]; then
        xmllint --xpath '//node[@text!=""]/@text' "$xml" >&2
        return 1
    fi
}

wait_for_text() {
    for attempt in 1 2 3; do
        dump_ui
        if [[ $(xmllint --xpath "boolean(//node[@text='$1'])" "$xml") == true ]]; then
            return 0
        fi
    done
    assert_text "$1"
}

"${adb[@]}" shell am force-stop "$package"
"${adb[@]}" shell am start -W -n "$package/.MainActivity" >/dev/null
dump_ui
tap 'Проверить Linux'
scroll_bounds=$(xmllint --xpath "string((//node[@scrollable='true'])[1]/@bounds)" "$xml")
read -r left top right bottom <<< "$(tr '[],' '   ' <<< "$scroll_bounds")"
"${adb[@]}" shell input swipe "$(((left+right)/2))" "$((bottom-30))" "$(((top+bottom)/2))" 350
wait_for_text 'Результат команды uname'

"${adb[@]}" shell am force-stop "$package"
"${adb[@]}" shell am start -W -n "$package/.MainActivity" >/dev/null
dump_ui
for run in 1 2; do
    tap 'Браузер Links'
    wait_for_text 'URL'
    "${adb[@]}" shell run-as "$package" sh -c "'test -S cache/wl-*/wayland-0'"
    bounds=$(xmllint --xpath "string(//node[@content-desc='Графическое окно Debian']/@bounds)" "$xml")
    read -r l t r b <<< "$(tr '[],' '   ' <<< "$bounds")"
    cell() { "${adb[@]}" shell input tap "$((l+(r-l)*$1/80))" "$((t+(b-t)*(2*$2+1)/28))"; }
    "${adb[@]}" shell input swipe "$((l+20))" "$((t+20))" "$(((l+r)/2))" "$(((t+b)/2))" 300
    "${adb[@]}" shell pidof links >/dev/null
    if [[ $run == 2 ]]; then
        cell 11 3
        sleep 0.5
        cell 20 5
        sleep 0.5
        "${adb[@]}" shell input text Dizzy123
        sleep 0.5
        if [[ -n ${2:-} ]]; then
            "${adb[@]}" exec-out screencap -p > "$2/browser-form.png"
        fi
    fi
    tap 'Назад'
    wait_for_text 'Браузер Links'
    if "${adb[@]}" shell pidof links dizzy-window libdizzyproot.so; then exit 1; fi
    "${adb[@]}" shell run-as "$package" sh -c "'set -- cache/wl-*; test ! -e \"\$1\"'"
done
printf '%s\n' 'Debian command, two Links sessions and socket cleanup verified.'
