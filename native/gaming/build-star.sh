#!/bin/sh
set -eu
bin=$(dirname "$DIZZY_ANDROID_LINKER")
src=$(dirname "$0")/star.c
out=$1
mkdir -p "$(dirname "$out")"
tmp=$(mktemp -d "$(dirname "$out")/../star.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
imports() {
    dll=$1
    shift
    printf '%s\n' "LIBRARY $dll.dll" EXPORTS "$@" > "$tmp/$dll.def"
    "$bin/llvm-dlltool" -m i386:x86-64 -d "$tmp/$dll.def" -l "$tmp/$dll.lib"
}
imports kernel32 GetModuleHandleA ExitProcess Sleep LoadLibraryA GetProcAddress
imports user32 RegisterClassA CreateWindowExA DefWindowProcA PeekMessageA TranslateMessage DispatchMessageA GetDC ReleaseDC GetClientRect SetWindowTextA MessageBoxA
imports gdi32 StretchDIBits SetTextColor SetBkMode TextOutA
"$bin/clang" --target=x86_64-pc-windows-msvc -O2 -ffreestanding -fno-stack-protector -c "$src" -o "$tmp/star.obj"
"$bin/lld-link" /entry:mainCRTStartup /subsystem:windows /nodefaultlib /timestamp:0 "/out:$out" "$tmp/star.obj" "$tmp"/*.lib
