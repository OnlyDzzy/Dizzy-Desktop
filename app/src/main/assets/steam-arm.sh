#!/bin/sh
set -eu
cd "$HOME/.local/share/Steam"
mkdir -p "$HOME/.steam" /tmp/dumps
for link in root steam; do
    if [ ! -e "$HOME/.steam/$link" ]; then ln -s ../.local/share/Steam "$HOME/.steam/$link"; fi
done
export DBUS_SESSION_BUS_ADDRESS=unix:path=/tmp/steam-bus
dbus-daemon --session --nofork --address="$DBUS_SESSION_BUS_ADDRESS" &
bus=$!
trap 'kill "$bus" 2>/dev/null || true' EXIT
export STEAM_RUNTIME=/ STEAM_STEAMRT_RECURSION_GUARD=1
export SDL_VIDEODRIVER=x11
export LD_LIBRARY_PATH="/opt/gpu/usr/lib/aarch64-linux-gnu:$PWD/steamrtarm64:/usr/lib/aarch64-linux-gnu:$HOME/runtime-1/arm-libs:$HOME/runtime-1/arm-runtime/lib/pulseaudio:$HOME/runtime-1/arm-runtime/lib/nss"
export LD_PRELOAD=/tmp/steam-arm.so
if [ -x steamrtarm64/steamwebhelper ]; then
    for so in steamui.so steamclient.so steamwebhelper; do
        /lib/ld-linux-aarch64.so.1 --list "steamrtarm64/$so" >/tmp/arm-deps 2>&1 || {
            echo "Steam ARM64 · $so" >/tmp/arm-error
            grep -Eo 'lib[A-Za-z0-9._+-]+\.so[.0-9]*' /tmp/arm-deps | tail -2 >>/tmp/arm-error || true
            exit 1
        }
    done
fi
echo client >/tmp/steam-stage
# Ask Valve to keep CEF sandboxing enabled even after a helper crash.
# The client can still add its own switches. Dizzy checks the actual children.
set -- ./steamrtarm64/steam -cef-force-sandbox
if [ "$DIZZY_ARM_GPU" = 1 ]; then
    # Keep the launcher's X11 window usable on servers without DRI3.
    # The WebHelper wrapper enables Vulkan for the Chromium interface.
    # Valve's bundled libstdc++ ends at GLIBCXX_3.4.28. Turnip needs .29.
    # Prefer the same C++ ABI as the successful probe, without replacing GTK.
    mkdir -p /tmp/arm-abi
    for lib in libstdc++.so.6 libgcc_s.so.1; do
        ln -s "/usr/lib/aarch64-linux-gnu/$lib" "/tmp/arm-abi/$lib"
    done
    set -- "$@" -cef-force-gpu
else
    set -- "$@" -cef-disable-gpu
fi
"$@" >/tmp/app.log 2>&1 &
client=$!
while kill -0 "$client" 2>/dev/null; do
    if [ -f /tmp/arm-helper ]; then
        echo browser >/tmp/steam-stage
        break
    fi
    sleep 1
done
rc=0
wait "$client" || rc=$?
if [ "${DIZZY_ARM_INSTALL:-0}" = 1 ] && [ -x steamrtarm64/steamwebhelper ]; then
    touch /tmp/steam-installed
    exit 0
fi
if [ ! -f /tmp/arm-helper ] || [ "$rc" != 0 ]; then
    echo "Steam ARM64 · код $rc" > /tmp/arm-error
    if [ -f /tmp/arm-helper ]; then echo "WebHelper запущен" >> /tmp/arm-error; fi
    exit 1
fi
