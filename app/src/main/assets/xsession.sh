#!/bin/sh
# One private X display per Dizzy window. Arguments come from the desktop entry.
set -eu
umask 077
cd "$HOME"
export XAUTHORITY="$XDG_RUNTIME_DIR/authority"
export GDK_BACKEND=x11 QT_QPA_PLATFORM=xcb SAL_USE_VCLPLUGIN=gen
# Keep Qt/X11 clients on a stable software path inside the Android TextureView.
# This avoids a black surface after touch scrolling in Qt applications such as Telegram.
export LIBGL_ALWAYS_SOFTWARE=1 QT_X11_NO_MITSHM=1 QT_XCB_GL_INTEGRATION=none QT_OPENGL=software
export QT_QUICK_BACKEND=software QSG_RHI_BACKEND=software
case "${1##*/}" in
    telegram-desktop|telegram) export QT_XCB_NO_XI2=1 ;;
esac
unset SESSION_MANAGER
touch "$XAUTHORITY"
mkdir -p /tmp/.X11-unix
xauth -f "$XAUTHORITY" add "$DISPLAY" MIT-MAGIC-COOKIE-1 "$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
Xwayland "$DISPLAY" -auth "$XAUTHORITY" -nolisten tcp -noreset -geometry "${XWAYLAND_GEOMETRY:-1024x576}" -glamor off -extension MIT-SHM &
server=$!
cleanup() {
    if [ -n "${bus:-}" ]; then kill "$bus" 2>/dev/null || true; fi
    if [ -n "${wm:-}" ]; then kill "$wm" 2>/dev/null || true; fi
    kill "$server" 2>/dev/null || true
    wait "$server" 2>/dev/null || true
}
trap cleanup EXIT
trap 'exit 1' INT TERM HUP
n=0
until xdpyinfo >/dev/null 2>&1; do
    kill -0 "$server" || exit 1
    n=$((n+1))
    if [ "$n" -gt 100 ]; then echo "XWayland не отвечает" >&2; exit 1; fi
    sleep .15
done
unset WAYLAND_DISPLAY
if [ -n "${DIZZY_X11_DRIVER:-}" ]; then
    test_window() (
        set -eu
        unset FEX_ENV LD_PRELOAD
        if [ "$DIZZY_X11_ABI" = x64 ]; then
            mkdir /tmp/guest-vk
            ln -s /tmp/usr/share/fex-emu/GuestThunks/libvulkan-guest.so /tmp/guest-vk/libvulkan.so.1
            export LD_LIBRARY_PATH=/usr/lib/x86_64-linux-gnu
            set -- /tmp/usr/bin/FEX /tmp/gpu-window-x64
        else
            set -- /tmp/gpu-window-arm64
        fi
        . /tmp/gpu-x11.sh
        exec /usr/bin/timeout -k 2 25 "$@" "$DIZZY_X11_DRIVER"
    )
    if test_window >/tmp/gpu-window.log 2>&1; then
        touch /tmp/gpu-window-ok
    else
        echo "$?" > /tmp/gpu-window-failed
    fi
fi
matchbox-window-manager -use_titlebar no &
wm=$!
case "${1##*/}" in
    libreoffice) shift; set -- /usr/lib/libreoffice/program/soffice.bin -env:UserInstallation=file:///root/.config/libreoffice/4 --norestore "$@" ;;
    vlc) shift; set -- /usr/bin/vlc -vv --no-one-instance ;;
esac
if [ "$1" = /tmp/steam-arm.sh ]; then
    /bin/sh /tmp/steam-arm.sh
    exit $?
fi
if [ "${2:-}" = "$HOME/.local/share/Steam/ubuntu12_32/steam" ]; then
    cd "$HOME/.local/share/Steam"
    export GALLIUM_DRIVER=softpipe __GLX_VENDOR_LIBRARY_NAME=mesa

    # On a fresh install the only executable is the i386 updater.
    # Restart PRoot so it can bind files created by the updater.
    if [ ! -s steamrt64/steam ] || [ ! -s steamrt64/steamwebhelper ]; then
        echo download > /tmp/steam-stage
        rc=0
        "$@" >/tmp/app.log 2>&1 || rc=$?
        if [ ! -s steamrt64/steam ] || [ ! -s steamrt64/steamwebhelper ]; then
            echo "Установщик Steam завершился ($rc). Не удалось загрузить клиент."
            tail -8 /tmp/app.log
            exit 1
        fi
        touch /tmp/steam-installed
        exit 0
    fi
    runtime=ubuntu12_32/steam-runtime
    lib="$PWD/$runtime"
    # Older restored profiles can retain the checksum while missing every link.
    runtime_links() {
        for alias in "$runtime"/usr/lib/i386-linux-gnu/*.so.*; do
            if [ -L "$alias" ] && [ -f "$alias" ]; then return 0; fi
        done
        return 1
    }
    if ! runtime_links || { [ -f "$runtime.tar.xz" ] && ! cmp -s "$runtime.tar.xz.checksum" "$runtime/.dizzy-tools"; }; then
        if [ ! -s "$runtime.tar.xz" ] || [ ! -s "$runtime.tar.xz.checksum" ]; then
            echo "Нет архива Steam Runtime или его контрольной суммы. Проверьте файлы клиента Steam."
            exit 1
        fi
        mkdir -p "$runtime"
        # A partial extraction must not be reused, even if a link was created.
        rm -f "$runtime/.dizzy-tools"
        echo unpack > /tmp/steam-stage
        tar -b 256 -xJf "$runtime.tar.xz" -C ubuntu12_32 --no-same-owner --wildcards 'steam-runtime/usr/lib/i386-linux-gnu/*' 'steam-runtime/lib/i386-linux-gnu/*' 'steam-runtime/usr/lib/x86_64-linux-gnu/*' 'steam-runtime/lib/x86_64-linux-gnu/*' 'steam-runtime/usr/libexec/*'
        runtime_links || { echo "Не удалось восстановить ссылки Steam Runtime"; exit 1; }
        cp "$runtime.tar.xz.checksum" "$runtime/.dizzy-tools"
    fi
    if [ -d "$runtime/usr/lib/i386-linux-gnu" ]; then
        export PATH="/tmp:$PATH"
        if [ -z "${DBUS_SESSION_BUS_ADDRESS:-}" ]; then
            export DBUS_SESSION_BUS_ADDRESS=unix:path=/tmp/steam-bus
            dbus-daemon --session --nofork --address="$DBUS_SESSION_BUS_ADDRESS" &
            bus=$!
        fi
        mkdir -p /tmp/dumps
        chmod 700 /tmp/dumps
        export STEAM_RUNTIME_STEAMRT=/tmp
        cat > /tmp/steam-runtime-launcher-service <<'EOF'
#!/bin/sh
exec /tmp/usr/bin/FEX "$HOME/.local/share/Steam/ubuntu12_32/steam-runtime/usr/libexec/steam-runtime-tools-0/x86_64-linux-gnu-srt-launcher-service" "$@"
EOF
        cat > /tmp/_v2-entry-point <<'EOF'
#!/bin/sh
unset FEX_ENV LD_PRELOAD
export FEX_ENV=LD_PRELOAD=/tmp/steam-threads.so
while [ "$#" -gt 0 ] && [ "$1" != "--" ]; do shift; done
[ "$#" -gt 1 ] || exit 2
shift
base="$HOME/.local/share/Steam"
lib="$base/ubuntu12_32/steam-runtime"
export LD_LIBRARY_PATH="/usr/lib/x86_64-linux-gnu:$base/ubuntu12_64:$lib/lib/x86_64-linux-gnu:$lib/usr/lib/x86_64-linux-gnu"
case "$1" in
    */steamwebhelper_sniper_wrap.sh) shift; set -- "$base/steamrt64/steamwebhelper" "$@" ;;
    */steamwebhelper) ;;
    *) exit 2 ;;
esac
export LD_LIBRARY_PATH="${1%/*}:$LD_LIBRARY_PATH"
echo browser > /tmp/steam-stage
exec /tmp/steam-x64-helper "$@"
EOF
        chmod 700 /tmp/steam-runtime-launcher-service /tmp/_v2-entry-point
    else
        echo "Не найдены библиотеки Steam Runtime"
        exit 1
    fi
    echo client > /tmp/steam-stage
    set -- /tmp/usr/bin/FEX "$PWD/steamrt64/steam"
    export STEAM_RUNTIME=/ STEAM_STEAMRT_RECURSION_GUARD=1
    export LD_LIBRARY_PATH="$PWD/steamrt64:/usr/lib/x86_64-linux-gnu:$PWD/ubuntu12_64:$lib/lib/x86_64-linux-gnu:$lib/usr/lib/x86_64-linux-gnu"
    export FEX_ENV=LD_PRELOAD=/tmp/steam-threads.so
    "$@" >/tmp/app.log 2>&1 &
    client=$!
    while kill -0 "$client" 2>/dev/null; do
        if [ -f /tmp/webhelper-failures ] && [ "$(wc -l < /tmp/webhelper-failures)" -ge 3 ]; then
            echo "Steam Linux · steamwebhelper аварийно завершился трижды. Вход пока недоступен."
            kill "$client" 2>/dev/null || true
            exit 1
        fi
        sleep 2
    done
    wait "$client" || { touch /tmp/steam-client-failed; tail -10 /tmp/app.log; exit 1; }
    exit 0
fi
echo "starting $1"
if [ "${DIZZY_X11_ABI:-}" = arm64 ] && [ -f /tmp/gpu-window-ok ]; then
    . /tmp/gpu-x11.sh
fi
"$@" > /tmp/app.log 2>&1 || { tail -25 /tmp/app.log; sleep 12; exit 1; }
