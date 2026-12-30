#!/bin/dash
set -eu
# Both Steam launch paths use this file. Keep the 32-bit updater, Steam and
# the WM out of the thunk environment. Never persist a change to the profile.
if [ "${DIZZY_X11_ABI:-}" = x64 ] && [ -f /tmp/gpu-window-ok ] && [ ! -f /tmp/gpu-helper-cpu ]; then
    echo attempt >> /tmp/gpu-helper-attempts
    if [ "$(wc -l < /tmp/gpu-helper-attempts)" -le 2 ]; then
        . /tmp/gpu-x11.sh
        for arg do
            shift
            case "$arg" in
                --disable-gpu|--disable-gpu-compositing|--disable-gpu-rasterization|--disable-gpu-early-init|--in-process-gpu|--use-angle=*|--use-gl=*) ;;
                *) set -- "$@" "$arg" ;;
            esac
        done
        echo "$$" > /tmp/gpu-helper
        exec /tmp/usr/bin/FEX "$@" --use-gl=angle --use-angle=vulkan --enable-gpu-rasterization \
            --disable-dev-shm-usage --disable-smooth-scrolling --force-prefers-reduced-motion
    fi
    touch /tmp/gpu-helper-cpu
fi
exec /tmp/usr/bin/FEX "$@" --disable-gpu --disable-dev-shm-usage --in-process-gpu --disable-smooth-scrolling --force-prefers-reduced-motion
