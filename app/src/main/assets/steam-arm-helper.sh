#!/bin/dash
set -eu
cd "$HOME/.local/share/Steam/steamrtarm64"
for arg do
    case "${arg%%=*}" in
        --no-sandbox|-no-sandbox|-no-cef-sandbox|-cef-disable-sandbox|--disable-seccomp-filter-sandbox)
            touch /tmp/arm-unsafe
            exit 1 ;;
    esac
done
echo "$$" > /tmp/arm-helper
# Steam can silently respawn a failed Chromium process without exiting.
# Limit retries to this session. Keep the saved GPU preference unchanged.
echo retry >> /tmp/arm-attempts
attempts=$(wc -l < /tmp/arm-attempts)
if [ "$attempts" -gt 3 ]; then
    touch /tmp/arm-restarts-exhausted
    exit 1
fi
if [ "$DIZZY_ARM_GPU" = 1 ] && [ "$attempts" -ge 3 ]; then
    DIZZY_ARM_GPU=0
    touch /tmp/arm-helper-cpu
fi
export LD_LIBRARY_PATH="/opt/gpu/usr/lib/aarch64-linux-gnu:$PWD:$HOME/runtime-1/arm-libs:/usr/lib/aarch64-linux-gnu:$HOME/runtime-1/arm-runtime/lib/pulseaudio:$HOME/runtime-1/arm-runtime/lib/nss"
export STEAM_RUNTIME=1
unset STEAM_STEAMRT_RECURSION_GUARD
export LD_PRELOAD=/tmp/steam-arm.so
export LIBGL_KOPPER_DISABLE=true
if [ "$DIZZY_ARM_GPU" = 1 ]; then
    unset LIBGL_ALWAYS_SOFTWARE
    export LD_LIBRARY_PATH="/tmp/arm-abi:$LD_LIBRARY_PATH"
    export VK_DRIVER_FILES="$DIZZY_ARM_ICD" VK_ICD_FILENAMES="$DIZZY_ARM_ICD"
    export __EGL_VENDOR_LIBRARY_FILENAMES=/opt/gpu/usr/share/glvnd/egl_vendor.d/50_mesa.json
    export LIBGL_DRIVERS_PATH=/opt/gpu/usr/lib/aarch64-linux-gnu/dri
    export MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink
    # Steam may supply switches saved by an earlier software session.
    # Preserve the remaining argv exactly, including whitespace in paths.
    for arg do
        shift
        case "$arg" in
            --disable-gpu|--in-process-gpu|--disable-gpu-compositing|--disable-gpu-early-init|--disable-gpu-rasterization|--use-angle=*|--use-gl=*) ;;
            *) set -- "$@" "$arg" ;;
        esac
    done
    set -- "$@" --use-gl=angle --use-angle=vulkan --enable-gpu-rasterization
else
    for arg do
        shift
        case "$arg" in
            --enable-gpu-rasterization|--use-angle=*|--use-gl=*|--enable-vulkan|--ignore-gpu-blocklist) ;;
            *) set -- "$@" "$arg" ;;
        esac
    done
    set -- "$@" --disable-gpu --disable-gpu-compositing --in-process-gpu
fi
exec "$PWD/steamwebhelper" "$@" --gtk-version=3 --disable-dev-shm-usage --no-proxy-server --disable-smooth-scrolling --force-prefers-reduced-motion >>/tmp/arm-helper.log 2>&1
