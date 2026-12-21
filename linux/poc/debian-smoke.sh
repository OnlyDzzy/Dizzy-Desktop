#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

container=dizzy-debian
image=debian:13-slim@sha256:ce37a7687975666b0c8a9df65d81d466f03c8bc7296f4e1d36ecc5e4a592e0e7

if [[ "$(id -u)" == 0 || "$(uname -m)" != aarch64 ]]; then
    printf '%s\n' 'Run on ARM64 Android inside Termux as an unprivileged user.' >&2
    exit 1
fi

case "${1:-}" in
    prepare)
        apt-get -o Acquire::Retries=2 update
        apt-get -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold \
            install -y --no-install-recommends proot-distro
        proot-distro install --name "$container" --architecture aarch64 "$image"
        ;;
    verify)
        printf 'Android UID: %s\n' "$(id -u)"
        guest() { proot-distro login --isolated "$container" -- "$@"; }
        guest /bin/sh -eu -c '
            . /etc/os-release
            test "$ID" = debian
            test "$VERSION_ID" = 13
            test "$(dpkg --print-architecture)" = arm64
            test "$PD_IMAGE" = "$1"
            printf "Guest: %s (%s)\n" "$PRETTY_NAME" "$(dpkg --print-architecture)"
        ' sh "$image"
        set +e
        guest /usr/bin/timeout --kill-after=2s 1s /usr/bin/sleep 30
        result=$?
        set -e
        if [[ "$result" != 124 ]]; then
            printf 'Unexpected timeout exit status: %s\n' "$result" >&2
            exit 1
        fi
        printf '%s\n' 'Guest timeout returned 124'
        for attempt in 1 2 3; do
            printf 'Guest launch %s\n' "$attempt"
            TIMEFORMAT='Wall time: %3R s'
            time guest /usr/bin/true
        done
        printf '%s\n' 'Debian ARM64 smoke test passed'
        ;;
    *)
        printf 'Usage: bash %s {prepare|verify}\n' "$0" >&2
        exit 2
        ;;
esac
