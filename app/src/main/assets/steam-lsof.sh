#!/bin/dash
case "$*" in
    "-P -F upnR -i TCP@127.0.0.1:"*) ;;
    *) exec /usr/bin/dizzy-lsof "$@" ;;
esac
port=${5##*:}
case "$port" in ''|*[!0-9]*) exit 1;; esac
if [ -f "/tmp/loopback/$port" ] && [ ! -L "/tmp/loopback/$port" ]; then
    read -r pid parent uid fd inode peer < "/tmp/loopback/$port"
    case "$pid:$parent:$uid:$fd:$peer" in *[!0-9:]*) exit 1;; esac
    case "$inode" in socket:\[*\]) ;; *) exit 1;; esac
    if [ "$(readlink "/proc/$pid/fd/$fd")" = "$inode" ] && [ "$uid" = "$(id -u)" ]; then
        printf 'p%s\nR%s\nu%s\nn127.0.0.1:%s->127.0.0.1:%s\n' "$pid" "$parent" "$uid" "$port" "$peer"
        exit 0
    fi
fi
exec /usr/bin/dizzy-lsof "$@"
