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
xauth -f "$XAUTHORITY" add "$DISPLAY" MIT-MAGIC-COOKIE-1 "$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
Xwayland "$DISPLAY" -auth "$XAUTHORITY" -nolisten tcp -noreset -geometry "${XWAYLAND_GEOMETRY:-1024x576}" -glamor off -extension MIT-SHM &
server=$!
cleanup() {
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
matchbox-window-manager -use_titlebar no &
wm=$!
case "${1##*/}" in
    libreoffice) shift; set -- /usr/lib/libreoffice/program/soffice.bin -env:UserInstallation=file:///root/.config/libreoffice/4 --norestore "$@" ;;
    vlc) shift; set -- /usr/bin/vlc -vv --no-one-instance ;;
esac
echo "starting $1"
"$@" > /tmp/app.log 2>&1 || { tail -25 /tmp/app.log; sleep 12; exit 1; }
