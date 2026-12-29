#!/bin/dash
if [ "${DIZZY_ARM_GPU:-}" != "" ] && [ "$#" = 2 ] && [ "$1" = -c ]; then
    for home in /home/dizzy /root; do
        arm="exec '$home/.local/share/Steam/steamrtarm64/steamwebhelper.sh'"
        case "$2" in
            "$arm "*) exec /bin/dash -c "exec /tmp/steam-arm-helper.sh${2#"$arm"}" ;;
        esac
    done
fi
prefix="exec '/home/dizzy/.local/share/Steam/steamrt64/steamwebhelper.sh'"
if [ "$#" = 2 ] && [ "$1" = -c ]; then
    case "$2" in
        "$prefix "*)
            echo browser > /tmp/steam-stage
            unset LD_PRELOAD
            export STEAM_RUNTIME=1
            unset STEAM_STEAMRT_RECURSION_GUARD
            base=/home/dizzy/.local/share/Steam
            cd "$base/steamrt64" || exit 1
            lib="$base/ubuntu12_32/steam-runtime"
            export LD_LIBRARY_PATH="$base/steamrt64:/usr/lib/x86_64-linux-gnu:$base/ubuntu12_64:$lib/lib/x86_64-linux-gnu:$lib/usr/lib/x86_64-linux-gnu"
            export FEX_ENV=LD_PRELOAD=/tmp/steam-threads.so
            /bin/dash -c "exec /tmp/usr/bin/FEX /home/dizzy/.local/share/Steam/steamrt64/steamwebhelper${2#"$prefix"} --disable-gpu --disable-dev-shm-usage --in-process-gpu --disable-smooth-scrolling --force-prefers-reduced-motion --no-proxy-server" 2>&1
            rc=$?
            case "$rc" in 133|139|134) echo "$rc" >> /tmp/webhelper-failures;; esac
            exit "$rc"
            ;;
    esac
fi
exec /bin/dash "$@"
